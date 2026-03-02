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

pub mod credential_broker;
pub mod workspace;

pub mod proto {
    pub mod enrollment {
        tonic::include_proto!("orthanc.enrollment.v1");
    }

    /// Orthanc proto namespace — nested to match prost's generated relative paths.
    /// The uruk proto references git types as `super::super::git::v1::*`, which
    /// resolves to `proto::orthanc::git::v1::*` from within `proto::orthanc::uruk::v1`.
    #[allow(clippy::module_inception)]
    pub mod orthanc {
        pub mod uruk {
            pub mod v1 {
                tonic::include_proto!("orthanc.uruk.v1");
            }
        }
        pub mod git {
            pub mod v1 {
                tonic::include_proto!("orthanc.git.v1");
            }
        }
    }

    // Re-export for convenience: keep existing `proto::uruk::*` and add `proto::git::*`.
    pub mod uruk {
        pub use super::orthanc::uruk::v1::*;
    }
    pub mod git {
        pub use super::orthanc::git::v1::*;
    }
}
