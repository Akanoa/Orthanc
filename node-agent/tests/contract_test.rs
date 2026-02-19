//! Contract tests: verify proto round-trip serialization for gRPC boundary types.
//! Per Constitution Principle II — contract tests validate cross-language boundaries.

use prost::Message;

use orthanc_agent::proto::enrollment::{
    EnrollNodeRequest, EnrollNodeResponse, NodeCapacityDeclaration,
};
use orthanc_agent::proto::observability::{
    Directive, DirectiveType, HeartbeatRequest, HeartbeatResponse, UrukState,
};

// --- EnrollNodeRequest / EnrollNodeResponse ---

#[test]
fn enroll_request_round_trip() {
    let request = EnrollNodeRequest {
        token_secret: "secret-token-123".into(),
        node_capacity: Some(NodeCapacityDeclaration {
            total_cpu_cores: 8.0,
            total_ram_mb: 16384,
            total_disk_storage_mb: 500,
        }),
        node_hostname: "worker-01".into(),
        node_os: "linux".into(),
        node_agent_version: "0.1.0".into(),
    };

    let mut buf = Vec::new();
    request.encode(&mut buf).unwrap();
    let decoded = EnrollNodeRequest::decode(&buf[..]).unwrap();

    assert_eq!(decoded.token_secret, "secret-token-123");
    assert_eq!(decoded.node_hostname, "worker-01");
    assert_eq!(decoded.node_os, "linux");
    assert_eq!(decoded.node_agent_version, "0.1.0");
    let cap = decoded.node_capacity.unwrap();
    assert_eq!(cap.total_cpu_cores, 8.0);
    assert_eq!(cap.total_ram_mb, 16384);
    assert_eq!(cap.total_disk_storage_mb, 500);
}

#[test]
fn enroll_response_accepted_round_trip() {
    let response = EnrollNodeResponse {
        accepted: true,
        rejection_reason: String::new(),
        node_id: "550e8400-e29b-41d4-a716-446655440000".into(),
        project_id: "660e8400-e29b-41d4-a716-446655440001".into(),
        client_certificate: b"-----BEGIN CERTIFICATE-----\nfake\n-----END CERTIFICATE-----"
            .to_vec(),
        client_private_key: b"-----BEGIN PRIVATE KEY-----\nfake\n-----END PRIVATE KEY-----"
            .to_vec(),
        ca_certificate: b"-----BEGIN CERTIFICATE-----\nfake-ca\n-----END CERTIFICATE-----".to_vec(),
        reserved_resources: None,
        existing_reservations: None,
    };

    let mut buf = Vec::new();
    response.encode(&mut buf).unwrap();
    let decoded = EnrollNodeResponse::decode(&buf[..]).unwrap();

    assert!(decoded.accepted);
    assert_eq!(decoded.node_id, "550e8400-e29b-41d4-a716-446655440000");
    assert_eq!(decoded.project_id, "660e8400-e29b-41d4-a716-446655440001");
    assert!(!decoded.client_certificate.is_empty());
    assert!(!decoded.client_private_key.is_empty());
    assert!(!decoded.ca_certificate.is_empty());
}

#[test]
fn enroll_response_rejected_round_trip() {
    let response = EnrollNodeResponse {
        accepted: false,
        rejection_reason: "token expired".into(),
        node_id: String::new(),
        project_id: String::new(),
        client_certificate: Vec::new(),
        client_private_key: Vec::new(),
        ca_certificate: Vec::new(),
        reserved_resources: None,
        existing_reservations: None,
    };

    let mut buf = Vec::new();
    response.encode(&mut buf).unwrap();
    let decoded = EnrollNodeResponse::decode(&buf[..]).unwrap();

    assert!(!decoded.accepted);
    assert_eq!(decoded.rejection_reason, "token expired");
    assert!(decoded.node_id.is_empty());
}

// --- HeartbeatRequest / HeartbeatResponse ---

#[test]
fn heartbeat_request_round_trip() {
    let request = HeartbeatRequest {
        node_id: "node-uuid-1".into(),
        uruk_id: String::new(),
        task_id: String::new(),
        fencing_token: 0,
        current_state: UrukState::Idle.into(),
        timestamp: Some(prost_types::Timestamp {
            seconds: 1700000000,
            nanos: 0,
        }),
        resource_usage: None,
        project_id: "project-uuid-1".into(),
        drain_complete: false,
    };

    let mut buf = Vec::new();
    request.encode(&mut buf).unwrap();
    let decoded = HeartbeatRequest::decode(&buf[..]).unwrap();

    assert_eq!(decoded.node_id, "node-uuid-1");
    assert_eq!(decoded.project_id, "project-uuid-1");
    assert_eq!(decoded.current_state, UrukState::Idle as i32);
    assert_eq!(decoded.timestamp.unwrap().seconds, 1700000000);
}

#[test]
fn heartbeat_response_with_drain_directive() {
    let response = HeartbeatResponse {
        acknowledged: true,
        directives: vec![Directive {
            r#type: DirectiveType::DirectiveDrainNode as i32,
            reason: "maintenance window".into(),
            directive_id: "dir-001".into(),
            target_task_id: String::new(),
        }],
    };

    let mut buf = Vec::new();
    response.encode(&mut buf).unwrap();
    let decoded = HeartbeatResponse::decode(&buf[..]).unwrap();

    assert!(decoded.acknowledged);
    assert_eq!(decoded.directives.len(), 1);
    let d = &decoded.directives[0];
    assert_eq!(d.r#type, DirectiveType::DirectiveDrainNode as i32);
    assert_eq!(d.reason, "maintenance window");
    assert_eq!(d.directive_id, "dir-001");
}

#[test]
fn heartbeat_response_with_unenroll_directive() {
    let response = HeartbeatResponse {
        acknowledged: true,
        directives: vec![Directive {
            r#type: DirectiveType::DirectiveUnenrollProject as i32,
            reason: "project removed".into(),
            directive_id: "dir-002".into(),
            target_task_id: String::new(),
        }],
    };

    let mut buf = Vec::new();
    response.encode(&mut buf).unwrap();
    let decoded = HeartbeatResponse::decode(&buf[..]).unwrap();

    assert_eq!(decoded.directives.len(), 1);
    assert_eq!(
        decoded.directives[0].r#type,
        DirectiveType::DirectiveUnenrollProject as i32
    );
}

#[test]
fn heartbeat_response_with_cancel_task_directive() {
    let response = HeartbeatResponse {
        acknowledged: true,
        directives: vec![Directive {
            r#type: DirectiveType::DirectiveCancelTask as i32,
            reason: "timeout".into(),
            directive_id: "dir-003".into(),
            target_task_id: "task-42".into(),
        }],
    };

    let mut buf = Vec::new();
    response.encode(&mut buf).unwrap();
    let decoded = HeartbeatResponse::decode(&buf[..]).unwrap();

    assert_eq!(decoded.directives.len(), 1);
    let d = &decoded.directives[0];
    assert_eq!(d.r#type, DirectiveType::DirectiveCancelTask as i32);
    assert_eq!(d.target_task_id, "task-42");
}

#[test]
fn heartbeat_response_empty_directives() {
    let response = HeartbeatResponse {
        acknowledged: true,
        directives: vec![],
    };

    let mut buf = Vec::new();
    response.encode(&mut buf).unwrap();
    let decoded = HeartbeatResponse::decode(&buf[..]).unwrap();

    assert!(decoded.acknowledged);
    assert!(decoded.directives.is_empty());
}
