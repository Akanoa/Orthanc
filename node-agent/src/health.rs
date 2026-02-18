use std::convert::Infallible;
use std::net::SocketAddr;

use http_body_util::Full;
use hyper::body::Bytes;
use hyper::server::conn::http1;
use hyper::service::service_fn;
use hyper::{Request, Response, StatusCode};
use hyper_util::rt::TokioIo;
use tokio::net::TcpListener;

use crate::shutdown::ShutdownSignal;

/// Handle an incoming HTTP request.
/// Returns 200 OK with body "OK\n" for path "/", 404 for everything else.
async fn handle_request(
    req: Request<hyper::body::Incoming>,
) -> Result<Response<Full<Bytes>>, Infallible> {
    if req.uri().path() == "/" {
        Ok(Response::builder()
            .status(StatusCode::OK)
            .header("content-type", "text/plain")
            .body(Full::new(Bytes::from("OK\n")))
            .unwrap())
    } else {
        Ok(Response::builder()
            .status(StatusCode::NOT_FOUND)
            .body(Full::new(Bytes::new()))
            .unwrap())
    }
}

/// Run the HTTP health/liveness server on the given port.
/// Returns when the shutdown signal is triggered or a bind error occurs.
pub async fn run_health_server(port: u16, mut shutdown: ShutdownSignal) -> Result<(), String> {
    let addr = SocketAddr::from(([0, 0, 0, 0], port));
    let listener = TcpListener::bind(addr)
        .await
        .map_err(|e| format!("failed to bind health server on port {port}: {e}"))?;

    tracing::info!(port = port, "health server listening");

    loop {
        tokio::select! {
            result = listener.accept() => {
                let (stream, _) = result.map_err(|e| format!("accept error: {e}"))?;
                let io = TokioIo::new(stream);
                tokio::spawn(async move {
                    if let Err(e) = http1::Builder::new()
                        .serve_connection(io, service_fn(handle_request))
                        .await
                    {
                        tracing::debug!(error = %e, "health connection error");
                    }
                });
            }
            _ = shutdown.recv() => {
                tracing::info!("health server shutting down");
                break;
            }
        }
    }

    Ok(())
}
