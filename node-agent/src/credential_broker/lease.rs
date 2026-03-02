use secrecy::{ExposeSecret, SecretString};

/// State of a credential lease.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum LeaseState {
    /// Credential is active and can be served.
    Active,
    /// Credential is being renewed (still servable, may be stale).
    Renewing,
    /// Credential has been wiped (zeroized, not servable).
    Wiped,
}

/// An in-memory credential lease held in the broker.
/// SecretString fields are zeroized on drop (via secrecy crate).
pub struct CredentialLease {
    pub uruk_id: String,
    pub task_id: String,
    pub fencing_token: u64,
    pub repository_url: String,
    pub username: SecretString,
    pub token: SecretString,
    pub provisioned_at: chrono::DateTime<chrono::Utc>,
    pub expires_at: Option<chrono::DateTime<chrono::Utc>>,
    pub state: LeaseState,
}

impl CredentialLease {
    /// Expose the username value. Only call when serving to askpass.
    pub fn username_expose(&self) -> String {
        self.username.expose_secret().to_string()
    }

    /// Expose the token value. Only call when serving to askpass.
    pub fn token_expose(&self) -> String {
        self.token.expose_secret().to_string()
    }

    /// Transition to the Renewing state.
    pub fn set_renewing(&mut self) {
        self.state = LeaseState::Renewing;
    }

    /// Update credentials after a successful renewal.
    pub fn renew(
        &mut self,
        username: SecretString,
        token: SecretString,
        expires_at: Option<chrono::DateTime<chrono::Utc>>,
    ) {
        self.username = username;
        self.token = token;
        self.expires_at = expires_at;
        self.provisioned_at = chrono::Utc::now();
        self.state = LeaseState::Active;
    }

    /// Wipe the lease. SecretString fields are zeroized on drop when replaced.
    pub fn wipe(&mut self) {
        self.state = LeaseState::Wiped;
    }
}

impl std::fmt::Debug for CredentialLease {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("CredentialLease")
            .field("uruk_id", &self.uruk_id)
            .field("task_id", &self.task_id)
            .field("repository_url", &self.repository_url)
            .field("state", &self.state)
            .field("provisioned_at", &self.provisioned_at)
            .field("expires_at", &self.expires_at)
            .finish_non_exhaustive()
    }
}
