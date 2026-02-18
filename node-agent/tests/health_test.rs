use orthanc_agent::health::run_health_server;
use orthanc_agent::shutdown::ShutdownCoordinator;

/// Find a random available port by binding to port 0.
async fn random_port() -> u16 {
    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    listener.local_addr().unwrap().port()
}

#[tokio::test]
async fn health_root_returns_200_ok_with_body() {
    let port = random_port().await;
    let (coordinator, signal) = ShutdownCoordinator::new();

    let handle = tokio::spawn(async move {
        run_health_server(port, signal).await.unwrap();
    });

    // Give the server a moment to bind
    tokio::time::sleep(std::time::Duration::from_millis(50)).await;

    let resp = reqwest::get(format!("http://127.0.0.1:{port}/"))
        .await
        .expect("GET / should succeed");

    assert_eq!(resp.status(), 200);
    assert_eq!(resp.headers().get("content-type").unwrap(), "text/plain");
    assert_eq!(resp.text().await.unwrap(), "OK\n");

    coordinator.trigger();
    handle.await.unwrap();
}

#[tokio::test]
async fn health_unknown_path_returns_404() {
    let port = random_port().await;
    let (coordinator, signal) = ShutdownCoordinator::new();

    let handle = tokio::spawn(async move {
        run_health_server(port, signal).await.unwrap();
    });

    tokio::time::sleep(std::time::Duration::from_millis(50)).await;

    let resp = reqwest::get(format!("http://127.0.0.1:{port}/nonexistent"))
        .await
        .expect("GET /nonexistent should succeed");

    assert_eq!(resp.status(), 404);

    coordinator.trigger();
    handle.await.unwrap();
}

#[tokio::test]
async fn health_post_returns_200() {
    let port = random_port().await;
    let (coordinator, signal) = ShutdownCoordinator::new();

    let handle = tokio::spawn(async move {
        run_health_server(port, signal).await.unwrap();
    });

    tokio::time::sleep(std::time::Duration::from_millis(50)).await;

    let client = reqwest::Client::new();
    let resp = client
        .post(format!("http://127.0.0.1:{port}/"))
        .send()
        .await
        .expect("POST / should succeed");

    assert_eq!(resp.status(), 200);

    coordinator.trigger();
    handle.await.unwrap();
}

#[tokio::test]
async fn health_shutdown_stops_server() {
    let port = random_port().await;
    let (coordinator, signal) = ShutdownCoordinator::new();

    let handle = tokio::spawn(async move {
        run_health_server(port, signal).await.unwrap();
    });

    tokio::time::sleep(std::time::Duration::from_millis(50)).await;

    // Verify server is alive
    let resp = reqwest::get(format!("http://127.0.0.1:{port}/"))
        .await
        .expect("server should be alive");
    assert_eq!(resp.status(), 200);

    // Trigger shutdown
    coordinator.trigger();
    handle.await.unwrap();

    // Server should no longer accept connections
    tokio::time::sleep(std::time::Duration::from_millis(50)).await;
    let result = reqwest::get(format!("http://127.0.0.1:{port}/")).await;
    assert!(result.is_err(), "server should be stopped after shutdown");
}

#[tokio::test]
async fn health_custom_port() {
    let port = random_port().await;
    let (coordinator, signal) = ShutdownCoordinator::new();

    let handle = tokio::spawn(async move {
        run_health_server(port, signal).await.unwrap();
    });

    tokio::time::sleep(std::time::Duration::from_millis(50)).await;

    let resp = reqwest::get(format!("http://127.0.0.1:{port}/"))
        .await
        .expect("server should respond on custom port");

    assert_eq!(resp.status(), 200);
    assert_eq!(resp.text().await.unwrap(), "OK\n");

    coordinator.trigger();
    handle.await.unwrap();
}

#[tokio::test]
async fn health_port_conflict_returns_error() {
    // Bind a listener to occupy a port
    let listener = tokio::net::TcpListener::bind("0.0.0.0:0").await.unwrap();
    let port = listener.local_addr().unwrap().port();

    let (_coordinator, signal) = ShutdownCoordinator::new();

    // Attempting to start health server on the same port should fail
    let result = run_health_server(port, signal).await;

    assert!(result.is_err(), "should fail when port is in use");
    let err = result.unwrap_err();
    assert!(
        err.contains(&port.to_string()),
        "error should mention the port number, got: {err}"
    );
}
