pub mod ai;
pub mod capability;
pub mod chat;
pub mod config;
pub mod connection;
pub mod credential;
pub mod enrollment;
pub mod health;
pub mod heartbeat;
pub mod pid;
pub mod shutdown;
pub mod watcher;

pub mod proto {
    pub mod enrollment {
        tonic::include_proto!("orthanc.enrollment.v1");
    }
    /// All types from `orthanc.uruk.v1` — includes observability and chat protos.
    pub mod uruk {
        tonic::include_proto!("orthanc.uruk.v1");
    }
}
