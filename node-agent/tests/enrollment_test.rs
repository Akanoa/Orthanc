//! Unit tests for enrollment logic: handle_enroll_response.

use orthanc_agent::enrollment::handle_enroll_response;
use orthanc_agent::proto::enrollment::EnrollNodeResponse;

fn accepted_response() -> EnrollNodeResponse {
    EnrollNodeResponse {
        accepted: true,
        rejection_reason: String::new(),
        node_id: "550e8400-e29b-41d4-a716-446655440000".into(),
        project_id: "660e8400-e29b-41d4-a716-446655440001".into(),
        client_certificate: b"cert".to_vec(),
        client_private_key: b"key".to_vec(),
        ca_certificate: b"ca".to_vec(),
        reserved_resources: None,
        existing_reservations: None,
    }
}

fn rejected_response(reason: &str) -> EnrollNodeResponse {
    EnrollNodeResponse {
        accepted: false,
        rejection_reason: reason.into(),
        node_id: String::new(),
        project_id: String::new(),
        client_certificate: Vec::new(),
        client_private_key: Vec::new(),
        ca_certificate: Vec::new(),
        reserved_resources: None,
        existing_reservations: None,
    }
}

#[test]
fn accepted_returns_ok_with_ids() {
    let resp = accepted_response();
    let result = handle_enroll_response(resp.clone());
    assert!(result.is_ok());

    let r = result.unwrap();
    assert_eq!(r.node_id, "550e8400-e29b-41d4-a716-446655440000");
    assert_eq!(r.project_id, "660e8400-e29b-41d4-a716-446655440001");
}

#[test]
fn rejected_returns_err_with_reason() {
    let result = handle_enroll_response(rejected_response("token expired"));
    assert!(result.is_err());

    let err = result.unwrap_err();
    assert!(
        err.contains("token expired"),
        "error should contain reason: {err}"
    );
}

#[test]
fn rejected_empty_reason_says_unknown() {
    let result = handle_enroll_response(rejected_response(""));
    assert!(result.is_err());

    let err = result.unwrap_err();
    assert!(
        err.contains("unknown reason"),
        "empty reason should say unknown: {err}"
    );
}

#[test]
fn token_never_in_error_message() {
    // Even if the token somehow appears in the rejection reason,
    // the error message should come from rejection_reason, not include
    // the original token. This test verifies handle_enroll_response
    // doesn't reference any token field.
    let result = handle_enroll_response(rejected_response("bad credentials"));
    let err = result.unwrap_err();

    // The error should only contain the rejection reason, not any token
    assert!(
        err.contains("bad credentials"),
        "error should contain rejection reason"
    );
    // Verify it doesn't contain "token_secret" field reference
    assert!(
        !err.contains("token_secret"),
        "error must not contain token_secret field"
    );
}
