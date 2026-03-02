/// Trait for IPC transport abstraction (Unix domain socket / Windows named pipe).
pub trait CredentialBrokerTransport: Send + Sync {
    /// Get the path/address of the IPC endpoint.
    fn path(&self) -> &str;

    /// Clean up the IPC endpoint (remove socket file, close pipe).
    fn cleanup(&self);
}

/// Unix domain socket transport.
#[cfg(unix)]
pub struct UnixSocketTransport {
    socket_path: String,
}

#[cfg(unix)]
impl CredentialBrokerTransport for UnixSocketTransport {
    fn path(&self) -> &str {
        &self.socket_path
    }

    fn cleanup(&self) {
        let _ = std::fs::remove_file(&self.socket_path);
    }
}

#[cfg(unix)]
impl Drop for UnixSocketTransport {
    fn drop(&mut self) {
        self.cleanup();
    }
}

/// Windows named pipe transport (placeholder — implemented in T039).
#[cfg(windows)]
pub struct WindowsPipeTransport {
    pipe_path: String,
}

#[cfg(windows)]
impl CredentialBrokerTransport for WindowsPipeTransport {
    fn path(&self) -> &str {
        &self.pipe_path
    }

    fn cleanup(&self) {
        // Named pipes are cleaned up when the last handle is closed
    }
}

/// Create the platform-appropriate transport for a given uruk_id.
pub fn create_transport(uruk_id: &str) -> Result<Box<dyn CredentialBrokerTransport>, String> {
    #[cfg(unix)]
    {
        let socket_path = format!("/tmp/orthanc-cred-{}", uruk_id);
        // Remove stale socket if it exists
        let _ = std::fs::remove_file(&socket_path);
        Ok(Box::new(UnixSocketTransport { socket_path }))
    }

    #[cfg(windows)]
    {
        let pipe_path = format!(r"\\.\pipe\orthanc-cred-{}", uruk_id);
        Ok(Box::new(WindowsPipeTransport { pipe_path }))
    }
}
