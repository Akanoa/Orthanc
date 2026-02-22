use std::path::PathBuf;
use std::time::Duration;

use tokio::sync::mpsc;

use crate::credential::{CredentialDiff, CredentialSnapshot};
use crate::shutdown::ShutdownSignal;

/// Watches the credential directory for changes via SIGHUP and periodic polling.
pub struct CredentialWatcher {
    credential_dir: PathBuf,
    poll_interval: Duration,
    snapshot: CredentialSnapshot,
}

impl CredentialWatcher {
    pub fn new(credential_dir: PathBuf, poll_interval: Duration) -> Self {
        let snapshot = CredentialSnapshot::scan(&credential_dir);
        Self {
            credential_dir,
            poll_interval,
            snapshot,
        }
    }

    /// Run the watcher loop. Scans on SIGHUP or poll timer, sends diffs via `diff_tx`.
    /// Returns when shutdown is signalled.
    pub async fn run(
        mut self,
        mut sighup_rx: mpsc::Receiver<()>,
        diff_tx: mpsc::Sender<CredentialDiff>,
        mut shutdown: ShutdownSignal,
    ) {
        let mut poll_interval = tokio::time::interval(self.poll_interval);
        // First tick fires immediately — skip it since we already scanned in new()
        poll_interval.tick().await;

        loop {
            tokio::select! {
                _ = sighup_rx.recv() => {
                    tracing::debug!("credential scan triggered by signal");
                }
                _ = poll_interval.tick() => {
                    tracing::debug!("credential scan triggered by poll timer");
                }
                _ = shutdown.recv() => {
                    tracing::debug!("credential watcher shutting down");
                    break;
                }
            }

            let new_snapshot = CredentialSnapshot::scan(&self.credential_dir);
            let diff = self.snapshot.diff(&new_snapshot);

            if !diff.is_empty() {
                for id in &diff.added {
                    tracing::info!(project_id = %id, "new enrollment detected");
                }
                for id in &diff.changed {
                    tracing::info!(project_id = %id, "credential change detected");
                }
                for id in &diff.removed {
                    tracing::debug!(project_id = %id, "credential directory removed");
                }

                if diff_tx.send(diff).await.is_err() {
                    tracing::debug!("diff channel closed, stopping watcher");
                    break;
                }
            }

            self.snapshot = new_snapshot;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::credential::REQUIRED_FILES;
    use crate::shutdown::ShutdownCoordinator;
    use std::fs;
    use uuid::Uuid;

    fn create_complete_credential(base: &std::path::Path, id: &Uuid) {
        let dir = base.join(id.to_string());
        fs::create_dir_all(&dir).unwrap();
        for file in &REQUIRED_FILES {
            fs::write(dir.join(file), b"test content").unwrap();
        }
    }

    #[tokio::test]
    async fn watcher_detects_new_credential_dir() {
        let dir = tempfile::tempdir().unwrap();
        let (diff_tx, mut diff_rx) = mpsc::channel(10);
        let (_sighup_tx, sighup_rx) = mpsc::channel(1);
        let (coordinator, signal) = ShutdownCoordinator::new();

        // Start watcher with very short poll interval
        let watcher = CredentialWatcher::new(dir.path().to_path_buf(), Duration::from_millis(50));

        let watcher_handle = tokio::spawn(async move {
            watcher.run(sighup_rx, diff_tx, signal).await;
        });

        // Add a credential directory
        let id = Uuid::new_v4();
        create_complete_credential(dir.path(), &id);

        // Wait for the watcher to detect it
        let diff = tokio::time::timeout(Duration::from_secs(2), diff_rx.recv())
            .await
            .expect("timeout waiting for diff")
            .expect("channel closed");

        assert_eq!(diff.added.len(), 1);
        assert_eq!(diff.added[0], id);

        coordinator.trigger();
        let _ = watcher_handle.await;
    }

    #[tokio::test]
    async fn watcher_sends_diff_on_signal() {
        let dir = tempfile::tempdir().unwrap();
        let (diff_tx, mut diff_rx) = mpsc::channel(10);
        let (sighup_tx, sighup_rx) = mpsc::channel(1);
        let (coordinator, signal) = ShutdownCoordinator::new();

        let watcher = CredentialWatcher::new(dir.path().to_path_buf(), Duration::from_secs(300));

        let watcher_handle = tokio::spawn(async move {
            watcher.run(sighup_rx, diff_tx, signal).await;
        });

        // Add a credential directory, then signal
        let id = Uuid::new_v4();
        create_complete_credential(dir.path(), &id);
        sighup_tx.send(()).await.unwrap();

        let diff = tokio::time::timeout(Duration::from_secs(2), diff_rx.recv())
            .await
            .expect("timeout waiting for diff")
            .expect("channel closed");

        assert_eq!(diff.added.len(), 1);
        assert_eq!(diff.added[0], id);

        coordinator.trigger();
        let _ = watcher_handle.await;
    }

    #[tokio::test]
    async fn watcher_coalesces_rapid_signals() {
        let dir = tempfile::tempdir().unwrap();
        let (diff_tx, mut diff_rx) = mpsc::channel(10);
        let (sighup_tx, sighup_rx) = mpsc::channel(1);
        let (coordinator, signal) = ShutdownCoordinator::new();

        let watcher = CredentialWatcher::new(dir.path().to_path_buf(), Duration::from_secs(300));

        let watcher_handle = tokio::spawn(async move {
            watcher.run(sighup_rx, diff_tx, signal).await;
        });

        // Send multiple rapid signals — channel(1) means extras are dropped
        let _ = sighup_tx.try_send(());
        let _ = sighup_tx.try_send(()); // This should be dropped (channel full)

        // Add a credential and send one more
        let id = Uuid::new_v4();
        create_complete_credential(dir.path(), &id);
        // Wait for the first (empty) signal to be processed
        tokio::time::sleep(Duration::from_millis(50)).await;
        sighup_tx.send(()).await.unwrap();

        let diff = tokio::time::timeout(Duration::from_secs(2), diff_rx.recv())
            .await
            .expect("timeout waiting for diff")
            .expect("channel closed");

        assert_eq!(diff.added.len(), 1);

        coordinator.trigger();
        let _ = watcher_handle.await;
    }
}
