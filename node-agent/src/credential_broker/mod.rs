pub mod lease;
pub mod renewal;
pub mod transport;

use std::collections::HashMap;
use std::sync::Arc;

use tokio::sync::Mutex;

use lease::{CredentialLease, LeaseState};
use transport::CredentialBrokerTransport;

/// In-memory credential store and IPC server. One per node agent process.
///
/// The broker stores credential leases keyed by `(uruk_id, repository_url)`,
/// and serves them to git processes via a `GIT_ASKPASS` IPC helper.
pub struct CredentialBroker {
    /// Leases keyed by (uruk_id, repository_url).
    leases: Arc<Mutex<HashMap<(String, String), CredentialLease>>>,
    /// IPC endpoints keyed by uruk_id.
    ipc_endpoints: HashMap<String, Box<dyn CredentialBrokerTransport>>,
    /// Background renewal task handles.
    renewal_handles: HashMap<(String, String), tokio::task::JoinHandle<()>>,
}

impl Default for CredentialBroker {
    fn default() -> Self {
        Self::new()
    }
}

impl CredentialBroker {
    pub fn new() -> Self {
        Self {
            leases: Arc::new(Mutex::new(HashMap::new())),
            ipc_endpoints: HashMap::new(),
            renewal_handles: HashMap::new(),
        }
    }

    /// Store a credential lease in the broker.
    pub async fn store_lease(&self, lease: CredentialLease) {
        let key = (lease.uruk_id.clone(), lease.repository_url.clone());
        tracing::debug!(
            uruk_id = %lease.uruk_id,
            repository_url = %lease.repository_url,
            "storing credential lease"
        );
        self.leases.lock().await.insert(key, lease);
    }

    /// Look up a credential by URL using exact match, then bidirectional prefix match.
    /// Returns the username or token depending on the requested type.
    ///
    /// Git's GIT_ASKPASS prompt only includes scheme+host (e.g., `https://gitlab.com`),
    /// while stored credentials use the full repository URL (e.g., `https://gitlab.com/org/repo.git`).
    /// Bidirectional prefix matching handles both directions.
    pub async fn lookup_by_url(&self, uruk_id: &str, url: &str, cred_type: &str) -> Option<String> {
        let leases = self.leases.lock().await;

        // Normalize URL for matching: lowercase host, strip trailing slash, strip .git suffix
        let normalized_url = normalize_url(url);

        // Exact match first
        let key = (uruk_id.to_string(), normalized_url.clone());
        if let Some(lease) = leases.get(&key) {
            if lease.state == LeaseState::Active || lease.state == LeaseState::Renewing {
                return match cred_type {
                    "username" => Some(lease.username_expose()),
                    "password" => Some(lease.token_expose()),
                    _ => None,
                };
            }
        }

        // Fallback: bidirectional prefix match across all leases for this uruk.
        // Check both directions:
        //   1. requested starts with stored (stored URL is shorter/equal)
        //   2. stored starts with requested (git prompt is scheme+host only)
        // Prefix must end at a URL boundary (/, :port, or end-of-string) to avoid
        // false positives like "https://gitlab.com" matching "https://gitlab.company.com".
        let mut best_match: Option<(&CredentialLease, usize)> = None;
        for ((uid, _repo_url), lease) in leases.iter() {
            if uid != uruk_id {
                continue;
            }
            if lease.state != LeaseState::Active && lease.state != LeaseState::Renewing {
                continue;
            }
            let lease_url = normalize_url(&lease.repository_url);
            let matches = is_url_prefix(&normalized_url, &lease_url)
                || is_url_prefix(&lease_url, &normalized_url);
            if matches {
                // Use the longer URL length as match score (more specific = better)
                let len = lease_url.len().max(normalized_url.len());
                if best_match.is_none()
                    || best_match
                        .as_ref()
                        .is_some_and(|(_, best_len)| len > *best_len)
                {
                    best_match = Some((lease, len));
                }
            }
        }

        best_match.and_then(|(lease, _)| match cred_type {
            "username" => Some(lease.username_expose()),
            "password" => Some(lease.token_expose()),
            _ => None,
        })
    }

    /// Wipe all credentials for a given uruk_id.
    pub async fn wipe_for_uruk(&mut self, uruk_id: &str) {
        tracing::debug!(uruk_id = %uruk_id, "wiping all credential leases");

        // Cancel renewal tasks
        let keys_to_remove: Vec<(String, String)> = self
            .renewal_handles
            .keys()
            .filter(|(uid, _)| uid == uruk_id)
            .cloned()
            .collect();
        for key in &keys_to_remove {
            if let Some(handle) = self.renewal_handles.remove(key) {
                handle.abort();
            }
        }

        // Wipe leases (SecretString fields are zeroized on drop)
        let mut leases = self.leases.lock().await;
        leases.retain(|(uid, _), _| uid != uruk_id);

        // Remove IPC endpoint
        if let Some(endpoint) = self.ipc_endpoints.remove(uruk_id) {
            endpoint.cleanup();
        }
    }

    /// Start the IPC server for a given uruk_id, returning the socket path.
    pub async fn start_ipc_server(&mut self, uruk_id: &str) -> Result<String, String> {
        let transport = transport::create_transport(uruk_id)?;
        let path = transport.path().to_string();
        let leases = Arc::clone(&self.leases);
        let uruk_id_owned = uruk_id.to_string();
        let path_clone = path.clone();

        tokio::spawn(async move {
            run_ipc_server(leases, &uruk_id_owned, &path_clone).await;
        });

        self.ipc_endpoints.insert(uruk_id.to_string(), transport);
        Ok(path)
    }

    /// Get the IPC socket path for a given uruk_id, if started.
    pub fn ipc_path(&self, uruk_id: &str) -> Option<&str> {
        self.ipc_endpoints.get(uruk_id).map(|t| t.path())
    }

    /// Get a shared reference to the leases map (for renewal tasks).
    pub fn leases(&self) -> Arc<Mutex<HashMap<(String, String), CredentialLease>>> {
        Arc::clone(&self.leases)
    }
}

/// Run the IPC server loop, accepting connections and serving credentials.
async fn run_ipc_server(
    leases: Arc<Mutex<HashMap<(String, String), CredentialLease>>>,
    uruk_id: &str,
    socket_path: &str,
) {
    #[cfg(unix)]
    {
        use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
        use tokio::net::UnixListener;

        let listener = match UnixListener::bind(socket_path) {
            Ok(l) => l,
            Err(e) => {
                tracing::error!(
                    uruk_id = %uruk_id,
                    path = %socket_path,
                    error = %e,
                    "failed to bind IPC socket"
                );
                return;
            }
        };

        // Set permissions to 0600
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = std::fs::set_permissions(socket_path, std::fs::Permissions::from_mode(0o600));
        }

        tracing::debug!(
            uruk_id = %uruk_id,
            path = %socket_path,
            "IPC server listening"
        );

        loop {
            let (stream, _) = match listener.accept().await {
                Ok(conn) => conn,
                Err(e) => {
                    tracing::debug!(error = %e, "IPC accept error");
                    continue;
                }
            };

            let leases = Arc::clone(&leases);
            let uruk_id = uruk_id.to_string();

            tokio::spawn(async move {
                let (reader, mut writer) = stream.into_split();
                let mut reader = BufReader::new(reader);
                let mut line = String::new();

                match reader.read_line(&mut line).await {
                    Ok(0) => return, // EOF
                    Ok(_) => {}
                    Err(e) => {
                        tracing::debug!(error = %e, "IPC read error");
                        return;
                    }
                }

                let line = line.trim_end();
                let response = match line.split_once('\t') {
                    Some((cred_type, url)) => {
                        let leases_guard = leases.lock().await;

                        // Bidirectional prefix match: git's GIT_ASKPASS prompt may contain
                        // only scheme+host (e.g., "https://gitlab.com") while stored URLs
                        // have the full path (e.g., "https://gitlab.com/org/repo.git"),
                        // or vice versa. Match in either direction with boundary checks.
                        let normalized_url = normalize_url(url);
                        let mut best_match: Option<(&CredentialLease, usize)> = None;

                        for ((uid, _), lease) in leases_guard.iter() {
                            if uid != &uruk_id {
                                continue;
                            }
                            if lease.state != LeaseState::Active
                                && lease.state != LeaseState::Renewing
                            {
                                continue;
                            }
                            let lease_url = normalize_url(&lease.repository_url);
                            let matches = is_url_prefix(&normalized_url, &lease_url)
                                || is_url_prefix(&lease_url, &normalized_url);
                            if matches {
                                let len = lease_url.len().max(normalized_url.len());
                                if best_match.is_none()
                                    || best_match
                                        .as_ref()
                                        .is_some_and(|(_, best_len)| len > *best_len)
                                {
                                    best_match = Some((lease, len));
                                }
                            }
                        }

                        match best_match {
                            Some((lease, _)) => match cred_type {
                                "username" => format!("{}\n", lease.username_expose()),
                                "password" => format!("{}\n", lease.token_expose()),
                                _ => "ERROR\tunknown credential type\n".to_string(),
                            },
                            None => {
                                tracing::debug!(
                                    uruk_id = %uruk_id,
                                    requested_url = %url,
                                    normalized_url = %normalized_url,
                                    lease_count = leases_guard.len(),
                                    "no credential lease matched for URL"
                                );
                                "ERROR\tno credentials configured for this repository\n".to_string()
                            }
                        }
                    }
                    None => "ERROR\tinvalid request format\n".to_string(),
                };

                let _ = writer.write_all(response.as_bytes()).await;
            });
        }
    }

    #[cfg(windows)]
    {
        // Windows named pipe support — placeholder for T039
        let _ = (&leases, socket_path);
        tracing::warn!(
            uruk_id = %uruk_id,
            "IPC server not yet implemented on Windows"
        );
    }
}

/// Check if `haystack` starts with `prefix` at a URL boundary.
///
/// A boundary means the character immediately after the prefix in the haystack
/// is `/`, `?`, `#`, `:`, or the strings are equal length.
/// This prevents `"https://gitlab.com"` from matching `"https://gitlab.company.com"`.
fn is_url_prefix(haystack: &str, prefix: &str) -> bool {
    if !haystack.starts_with(prefix) {
        return false;
    }
    // Exact match or prefix ends at a URL boundary
    haystack.len() == prefix.len()
        || matches!(
            haystack.as_bytes().get(prefix.len()),
            Some(b'/' | b'?' | b'#' | b':')
        )
}

/// Normalize a URL for comparison: lowercase host, strip trailing slashes, strip `.git` suffix.
fn normalize_url(url: &str) -> String {
    let url = url.trim_end_matches('/');
    let url = url.strip_suffix(".git").unwrap_or(url);
    // Lowercase just the host portion
    if let Some(scheme_end) = url.find("://") {
        let after_scheme = &url[scheme_end + 3..];
        let (host, rest) = match after_scheme.find('/') {
            Some(pos) => (&after_scheme[..pos], &after_scheme[pos..]),
            None => (after_scheme, ""),
        };
        format!("{}{}{}", &url[..scheme_end + 3], host.to_lowercase(), rest)
    } else {
        url.to_lowercase()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_url_strips_trailing_slash() {
        assert_eq!(
            normalize_url("https://github.com/org/repo/"),
            "https://github.com/org/repo"
        );
    }

    #[test]
    fn normalize_url_lowercases_host() {
        assert_eq!(
            normalize_url("https://GitHub.COM/Org/Repo"),
            "https://github.com/Org/Repo"
        );
    }

    #[test]
    fn normalize_url_preserves_path_case() {
        assert_eq!(
            normalize_url("https://gitlab.com/MyOrg/MyRepo.git"),
            "https://gitlab.com/MyOrg/MyRepo"
        );
    }

    #[test]
    fn normalize_url_strips_git_suffix() {
        assert_eq!(
            normalize_url("https://gitlab.com/org/repo.git"),
            "https://gitlab.com/org/repo"
        );
    }

    #[test]
    fn normalize_url_strips_git_suffix_and_trailing_slash() {
        assert_eq!(
            normalize_url("https://gitlab.com/org/repo.git/"),
            "https://gitlab.com/org/repo"
        );
    }

    #[test]
    fn normalize_url_host_only() {
        assert_eq!(normalize_url("https://gitlab.com"), "https://gitlab.com");
    }

    #[tokio::test]
    async fn lookup_matches_host_only_against_full_url() {
        // Git's GIT_ASKPASS prompt sends scheme+host only (e.g., "https://gitlab.com")
        // but credentials are stored with the full repository URL.
        let broker = CredentialBroker::new();
        let lease = CredentialLease {
            uruk_id: "task-1".to_string(),
            task_id: "task-1".to_string(),
            fencing_token: 0,
            repository_url: "https://gitlab.com/org/repo.git".to_string(),
            username: secrecy::SecretString::from("deploy-token".to_string()),
            token: secrecy::SecretString::from("glpat-secret123".to_string()),
            provisioned_at: chrono::Utc::now(),
            expires_at: None,
            state: LeaseState::Active,
        };
        broker.store_lease(lease).await;

        // Lookup with host-only URL (what git sends)
        let username = broker
            .lookup_by_url("task-1", "https://gitlab.com", "username")
            .await;
        assert_eq!(username.as_deref(), Some("deploy-token"));

        let password = broker
            .lookup_by_url("task-1", "https://gitlab.com", "password")
            .await;
        assert_eq!(password.as_deref(), Some("glpat-secret123"));
    }

    #[tokio::test]
    async fn lookup_matches_full_url_against_full_url() {
        let broker = CredentialBroker::new();
        let lease = CredentialLease {
            uruk_id: "task-1".to_string(),
            task_id: "task-1".to_string(),
            fencing_token: 0,
            repository_url: "https://gitlab.com/org/repo.git".to_string(),
            username: secrecy::SecretString::from("user".to_string()),
            token: secrecy::SecretString::from("token".to_string()),
            provisioned_at: chrono::Utc::now(),
            expires_at: None,
            state: LeaseState::Active,
        };
        broker.store_lease(lease).await;

        // Lookup with full URL (exact match after normalization strips .git)
        let result = broker
            .lookup_by_url("task-1", "https://gitlab.com/org/repo.git", "username")
            .await;
        assert_eq!(result.as_deref(), Some("user"));
    }

    #[tokio::test]
    async fn lookup_no_match_different_host() {
        let broker = CredentialBroker::new();
        let lease = CredentialLease {
            uruk_id: "task-1".to_string(),
            task_id: "task-1".to_string(),
            fencing_token: 0,
            repository_url: "https://gitlab.com/org/repo.git".to_string(),
            username: secrecy::SecretString::from("user".to_string()),
            token: secrecy::SecretString::from("token".to_string()),
            provisioned_at: chrono::Utc::now(),
            expires_at: None,
            state: LeaseState::Active,
        };
        broker.store_lease(lease).await;

        // Different host should not match
        let result = broker
            .lookup_by_url("task-1", "https://github.com", "username")
            .await;
        assert!(result.is_none());
    }

    #[tokio::test]
    async fn lookup_no_match_different_uruk() {
        let broker = CredentialBroker::new();
        let lease = CredentialLease {
            uruk_id: "task-1".to_string(),
            task_id: "task-1".to_string(),
            fencing_token: 0,
            repository_url: "https://gitlab.com/org/repo.git".to_string(),
            username: secrecy::SecretString::from("user".to_string()),
            token: secrecy::SecretString::from("token".to_string()),
            provisioned_at: chrono::Utc::now(),
            expires_at: None,
            state: LeaseState::Active,
        };
        broker.store_lease(lease).await;

        // Different uruk_id should not match
        let result = broker
            .lookup_by_url("task-2", "https://gitlab.com", "username")
            .await;
        assert!(result.is_none());
    }

    // ── Non-regression tests for the bidirectional URL matching fix ──
    // Regression: git push failed with "no credentials configured" because
    // GIT_ASKPASS sends scheme+host only while broker stores full repo URL.

    #[tokio::test]
    async fn regression_git_push_prompt_matches_stored_full_url() {
        // Exact production scenario: control-plane stores
        // "https://gitlab.com/org/repo.git", git push prompts for
        // "https://gitlab.com" (scheme+host only).
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "task-42",
                "https://gitlab.com/mycompany/myproject.git",
                "deploy-bot",
                "glpat-xxxxxxxxxxxx",
            ))
            .await;

        // Simulate git push: "Username for 'https://gitlab.com': "
        let user = broker
            .lookup_by_url("task-42", "https://gitlab.com", "username")
            .await;
        assert_eq!(
            user.as_deref(),
            Some("deploy-bot"),
            "push username lookup must succeed"
        );

        let pass = broker
            .lookup_by_url("task-42", "https://gitlab.com", "password")
            .await;
        assert_eq!(
            pass.as_deref(),
            Some("glpat-xxxxxxxxxxxx"),
            "push password lookup must succeed"
        );
    }

    #[tokio::test]
    async fn regression_git_clone_prompt_matches_stored_full_url() {
        // Clone also uses scheme+host only in the askpass prompt.
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "task-1",
                "https://github.com/org/repo.git",
                "x-access-token",
                "ghp_abc123",
            ))
            .await;

        let user = broker
            .lookup_by_url("task-1", "https://github.com", "username")
            .await;
        assert_eq!(user.as_deref(), Some("x-access-token"));
    }

    #[tokio::test]
    async fn regression_url_with_and_without_git_suffix() {
        // Stored with .git, requested without (or vice versa).
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "t1",
                "https://gitlab.com/org/repo.git",
                "u1",
                "p1",
            ))
            .await;

        // Request without .git suffix
        let result = broker
            .lookup_by_url("t1", "https://gitlab.com/org/repo", "username")
            .await;
        assert_eq!(
            result.as_deref(),
            Some("u1"),
            ".git suffix mismatch must not prevent match"
        );

        // Request with .git suffix (exact match after normalization)
        let result = broker
            .lookup_by_url("t1", "https://gitlab.com/org/repo.git", "username")
            .await;
        assert_eq!(result.as_deref(), Some("u1"));
    }

    #[tokio::test]
    async fn multiple_repos_same_host_most_specific_wins() {
        // Two repos on the same GitLab instance — must return the correct credential.
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "t1",
                "https://gitlab.com/team-a/frontend.git",
                "user-a",
                "token-a",
            ))
            .await;
        broker
            .store_lease(make_lease(
                "t1",
                "https://gitlab.com/team-b/backend.git",
                "user-b",
                "token-b",
            ))
            .await;

        // Full URL lookup returns exact repo credential
        let result = broker
            .lookup_by_url("t1", "https://gitlab.com/team-a/frontend", "username")
            .await;
        assert_eq!(result.as_deref(), Some("user-a"));

        let result = broker
            .lookup_by_url("t1", "https://gitlab.com/team-b/backend", "username")
            .await;
        assert_eq!(result.as_deref(), Some("user-b"));

        // Host-only lookup returns *some* credential (either is acceptable
        // since both are for the same host — the important thing is it doesn't fail)
        let result = broker
            .lookup_by_url("t1", "https://gitlab.com", "username")
            .await;
        assert!(
            result.is_some(),
            "host-only lookup must match at least one repo on that host"
        );
    }

    #[tokio::test]
    async fn wiped_lease_not_returned() {
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "t1",
                "https://gitlab.com/org/repo.git",
                "user",
                "token",
            ))
            .await;

        // Verify credential is accessible
        let result = broker
            .lookup_by_url("t1", "https://gitlab.com", "username")
            .await;
        assert!(result.is_some());

        // Manually set lease state to Wiped
        {
            let mut leases = broker.leases.lock().await;
            for lease in leases.values_mut() {
                lease.wipe();
            }
        }

        // Wiped credentials must not be served
        let result = broker
            .lookup_by_url("t1", "https://gitlab.com", "username")
            .await;
        assert!(result.is_none(), "wiped credential must not be returned");
    }

    #[tokio::test]
    async fn host_with_port_matches() {
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "t1",
                "https://gitlab.example.com:8443/org/repo.git",
                "user",
                "token",
            ))
            .await;

        // Git prompt includes port: "Username for 'https://gitlab.example.com:8443': "
        let result = broker
            .lookup_by_url("t1", "https://gitlab.example.com:8443", "username")
            .await;
        assert_eq!(result.as_deref(), Some("user"));

        // Wrong port must not match
        let result = broker
            .lookup_by_url("t1", "https://gitlab.example.com:9999", "username")
            .await;
        assert!(result.is_none(), "different port must not match");
    }

    #[tokio::test]
    async fn host_case_insensitive_match() {
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "t1",
                "https://GitLab.COM/Org/Repo.git",
                "user",
                "token",
            ))
            .await;

        // Git normalizes host to lowercase in prompts
        let result = broker
            .lookup_by_url("t1", "https://gitlab.com", "username")
            .await;
        assert_eq!(
            result.as_deref(),
            Some("user"),
            "host matching must be case-insensitive"
        );
    }

    #[tokio::test]
    async fn partial_host_no_false_positive() {
        // "https://gitlab.com" must NOT match "https://gitlab.company.com/org/repo"
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "t1",
                "https://gitlab.company.com/org/repo.git",
                "user",
                "token",
            ))
            .await;

        let result = broker
            .lookup_by_url("t1", "https://gitlab.com", "username")
            .await;
        assert!(
            result.is_none(),
            "partial host prefix must not match a different domain"
        );
    }

    #[tokio::test]
    async fn http_vs_https_no_match() {
        let broker = CredentialBroker::new();
        broker
            .store_lease(make_lease(
                "t1",
                "https://gitlab.com/org/repo.git",
                "user",
                "token",
            ))
            .await;

        // http != https
        let result = broker
            .lookup_by_url("t1", "http://gitlab.com", "username")
            .await;
        assert!(result.is_none(), "http must not match https credential");
    }

    // ── Unit tests for is_url_prefix boundary logic ──

    #[test]
    fn url_prefix_exact_match() {
        assert!(is_url_prefix("https://gitlab.com", "https://gitlab.com"));
    }

    #[test]
    fn url_prefix_with_path_boundary() {
        assert!(is_url_prefix(
            "https://gitlab.com/org/repo",
            "https://gitlab.com"
        ));
    }

    #[test]
    fn url_prefix_rejects_partial_host() {
        // "gitlab.com" is a string prefix of "gitlab.company.com" but NOT a URL prefix
        assert!(!is_url_prefix(
            "https://gitlab.company.com/org/repo",
            "https://gitlab.com"
        ));
    }

    #[test]
    fn url_prefix_with_port_boundary() {
        assert!(is_url_prefix(
            "https://gitlab.com:8443/org/repo",
            "https://gitlab.com"
        ));
    }

    #[test]
    fn url_prefix_rejects_non_boundary() {
        assert!(!is_url_prefix(
            "https://gitlab.commando.io",
            "https://gitlab.com"
        ));
    }

    /// Helper to construct a test lease with minimal boilerplate.
    fn make_lease(uruk_id: &str, repo_url: &str, username: &str, token: &str) -> CredentialLease {
        CredentialLease {
            uruk_id: uruk_id.to_string(),
            task_id: uruk_id.to_string(),
            fencing_token: 0,
            repository_url: repo_url.to_string(),
            username: secrecy::SecretString::from(username.to_string()),
            token: secrecy::SecretString::from(token.to_string()),
            provisioned_at: chrono::Utc::now(),
            expires_at: None,
            state: LeaseState::Active,
        }
    }
}
