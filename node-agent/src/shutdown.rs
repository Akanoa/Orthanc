use tokio::sync::{mpsc, watch};

/// Coordinates graceful shutdown across multiple async tasks.
pub struct ShutdownCoordinator {
    tx: watch::Sender<bool>,
}

/// A cloneable handle that tasks use to detect shutdown.
#[derive(Clone)]
pub struct ShutdownSignal {
    rx: watch::Receiver<bool>,
}

impl ShutdownCoordinator {
    /// Create a new shutdown coordinator and its signal.
    pub fn new() -> (Self, ShutdownSignal) {
        let (tx, rx) = watch::channel(false);
        (Self { tx }, ShutdownSignal { rx })
    }

    /// Trigger shutdown for all signal holders.
    pub fn trigger(&self) {
        let _ = self.tx.send(true);
    }
}

impl ShutdownSignal {
    /// Wait until shutdown is signalled. Returns immediately if already triggered.
    pub async fn recv(&mut self) {
        // If already true, return immediately
        if *self.rx.borrow() {
            return;
        }
        // Wait for change to true
        while self.rx.changed().await.is_ok() {
            if *self.rx.borrow() {
                return;
            }
        }
    }

    /// Check if shutdown has been triggered without waiting.
    pub fn is_triggered(&self) -> bool {
        *self.rx.borrow()
    }
}

/// Register OS signal handlers. First signal triggers shutdown,
/// second signal force-exits.
pub async fn wait_for_signal(coordinator: ShutdownCoordinator) {
    wait_for_first_signal().await;
    coordinator.trigger();
    wait_for_second_signal().await;
    std::process::exit(1);
}

#[cfg(unix)]
async fn wait_for_first_signal() {
    use tokio::signal::unix::{signal, SignalKind};

    let mut sigterm = signal(SignalKind::terminate()).expect("failed to register SIGTERM");
    let mut sigint = signal(SignalKind::interrupt()).expect("failed to register SIGINT");

    tokio::select! {
        _ = sigterm.recv() => {
            tracing::info!("received SIGTERM, initiating graceful shutdown");
        }
        _ = sigint.recv() => {
            tracing::info!("received SIGINT, initiating graceful shutdown");
        }
    }
}

#[cfg(unix)]
async fn wait_for_second_signal() {
    use tokio::signal::unix::{signal, SignalKind};

    let mut sigterm = signal(SignalKind::terminate()).expect("failed to register SIGTERM");
    let mut sigint = signal(SignalKind::interrupt()).expect("failed to register SIGINT");

    tokio::select! {
        _ = sigterm.recv() => {
            tracing::warn!("received second SIGTERM, forcing exit");
        }
        _ = sigint.recv() => {
            tracing::warn!("received second SIGINT, forcing exit");
        }
    }
}

#[cfg(windows)]
async fn wait_for_first_signal() {
    tokio::signal::ctrl_c()
        .await
        .expect("failed to register Ctrl+C handler");
    tracing::info!("received Ctrl+C, initiating graceful shutdown");
}

#[cfg(windows)]
async fn wait_for_second_signal() {
    tokio::signal::ctrl_c()
        .await
        .expect("failed to register Ctrl+C handler");
    tracing::warn!("received second Ctrl+C, forcing exit");
}

/// Create a channel that receives a message on each SIGHUP (Unix only).
/// On Windows, returns a receiver whose sender is immediately dropped (never fires).
/// The channel is bounded(1) so multiple rapid SIGHUPs coalesce into one scan.
pub fn reload_signal() -> mpsc::Receiver<()> {
    let (tx, rx) = mpsc::channel(1);

    #[cfg(unix)]
    {
        tokio::spawn(async move {
            use tokio::signal::unix::{signal, SignalKind};
            let mut sighup =
                signal(SignalKind::hangup()).expect("failed to register SIGHUP handler");
            loop {
                sighup.recv().await;
                tracing::info!("received SIGHUP, triggering credential scan");
                // If the channel is full (previous signal not yet consumed), this
                // silently drops — which is the desired coalescing behavior.
                let _ = tx.try_send(());
            }
        });
    }

    #[cfg(windows)]
    drop(tx); // Immediately drop sender — receiver will return None on recv()

    rx
}
