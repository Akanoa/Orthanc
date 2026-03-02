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

    /// Look up a credential by URL using exact match.
    /// Returns the username or token depending on the requested type.
    pub async fn lookup_by_url(&self, uruk_id: &str, url: &str, cred_type: &str) -> Option<String> {
        let leases = self.leases.lock().await;

        // Normalize URL for matching: lowercase host, strip trailing slash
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

        // Fallback: longest prefix match across all leases for this uruk
        let mut best_match: Option<(&CredentialLease, usize)> = None;
        for ((uid, _repo_url), lease) in leases.iter() {
            if uid != uruk_id {
                continue;
            }
            if lease.state != LeaseState::Active && lease.state != LeaseState::Renewing {
                continue;
            }
            let lease_url = normalize_url(&lease.repository_url);
            if normalized_url.starts_with(&lease_url) {
                let len = lease_url.len();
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

                        // Look up by URL prefix match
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
                            if normalized_url.starts_with(&lease_url) {
                                let len = lease_url.len();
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

/// Normalize a URL for comparison: lowercase host, strip trailing slashes.
fn normalize_url(url: &str) -> String {
    let url = url.trim_end_matches('/');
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
            "https://gitlab.com/MyOrg/MyRepo.git"
        );
    }
}
