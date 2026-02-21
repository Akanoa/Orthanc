//! Unit tests for CredentialStore: save, load, .bak rotation, permissions.

use orthanc_agent::credential::{expand_path, CredentialStore};
use orthanc_agent::proto::enrollment::EnrollNodeResponse;
use std::path::PathBuf;
use uuid::Uuid;

fn make_enroll_response(node_id: &str, project_id: &str) -> EnrollNodeResponse {
    EnrollNodeResponse {
        accepted: true,
        rejection_reason: String::new(),
        node_id: node_id.into(),
        project_id: project_id.into(),
        client_certificate: b"-----BEGIN CERTIFICATE-----\nclient\n-----END CERTIFICATE-----"
            .to_vec(),
        client_private_key: b"-----BEGIN PRIVATE KEY-----\nkey\n-----END PRIVATE KEY-----".to_vec(),
        ca_certificate: b"-----BEGIN CERTIFICATE-----\nca\n-----END CERTIFICATE-----".to_vec(),
        reserved_resources: None,
        existing_reservations: None,
    }
}

#[test]
fn save_creates_pem_files_and_metadata() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());
    let project_id = Uuid::new_v4();
    let node_id = Uuid::new_v4();

    let response = make_enroll_response(&node_id.to_string(), &project_id.to_string());
    store
        .save(project_id, &response, "https://cp.example.com")
        .unwrap();

    let proj_dir = dir.path().join(project_id.to_string());
    assert!(proj_dir.join("client-cert.pem").exists());
    assert!(proj_dir.join("client-key.pem").exists());
    assert!(proj_dir.join("ca-cert.pem").exists());
    assert!(proj_dir.join("enrollment.json").exists());

    // Verify content
    let cert = std::fs::read(proj_dir.join("client-cert.pem")).unwrap();
    assert_eq!(cert, response.client_certificate);
}

#[cfg(unix)]
#[test]
fn save_sets_unix_permissions() {
    use std::os::unix::fs::PermissionsExt;

    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());
    let project_id = Uuid::new_v4();
    let node_id = Uuid::new_v4();

    let response = make_enroll_response(&node_id.to_string(), &project_id.to_string());
    store
        .save(project_id, &response, "https://cp.example.com")
        .unwrap();

    let proj_dir = dir.path().join(project_id.to_string());

    // Directory should be 0700
    let dir_perms = std::fs::metadata(&proj_dir).unwrap().permissions();
    assert_eq!(dir_perms.mode() & 0o777, 0o700);

    // Files should be 0600
    let file_perms = std::fs::metadata(proj_dir.join("client-key.pem"))
        .unwrap()
        .permissions();
    assert_eq!(file_perms.mode() & 0o777, 0o600);
}

#[test]
fn load_reads_back_saved_credentials() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());
    let project_id = Uuid::new_v4();
    let node_id = Uuid::new_v4();

    let response = make_enroll_response(&node_id.to_string(), &project_id.to_string());
    store
        .save(project_id, &response, "https://cp.example.com")
        .unwrap();

    let cred = store.load(project_id).unwrap();
    assert_eq!(cred.metadata.project_id, project_id);
    assert_eq!(cred.metadata.node_id, node_id);
    assert_eq!(cred.metadata.control_plane_url, "https://cp.example.com");
    assert_eq!(cred.client_cert_pem, response.client_certificate);
    assert_eq!(cred.client_key_pem, response.client_private_key);
    assert_eq!(cred.ca_cert_pem, response.ca_certificate);
}

#[test]
fn save_over_existing_creates_bak_files() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());
    let project_id = Uuid::new_v4();
    let node_id = Uuid::new_v4();

    let response1 = make_enroll_response(&node_id.to_string(), &project_id.to_string());
    store
        .save(project_id, &response1, "https://cp1.example.com")
        .unwrap();

    // Save again — should create .bak files
    let node_id2 = Uuid::new_v4();
    let response2 = make_enroll_response(&node_id2.to_string(), &project_id.to_string());
    store
        .save(project_id, &response2, "https://cp2.example.com")
        .unwrap();

    let proj_dir = dir.path().join(project_id.to_string());
    assert!(proj_dir.join("client-cert.pem.bak").exists());
    assert!(proj_dir.join("client-key.pem.bak").exists());
    assert!(proj_dir.join("ca-cert.pem.bak").exists());
    assert!(proj_dir.join("enrollment.json.bak").exists());

    // Current files should be the new values
    let cred = store.load(project_id).unwrap();
    assert_eq!(cred.metadata.node_id, node_id2);
    assert_eq!(cred.metadata.control_plane_url, "https://cp2.example.com");
}

#[test]
fn third_enrollment_overwrites_bak() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());
    let project_id = Uuid::new_v4();

    // First enrollment
    let r1 = make_enroll_response(&Uuid::new_v4().to_string(), &project_id.to_string());
    store
        .save(project_id, &r1, "https://cp1.example.com")
        .unwrap();

    // Second enrollment — creates .bak of first
    let r2 = make_enroll_response(&Uuid::new_v4().to_string(), &project_id.to_string());
    store
        .save(project_id, &r2, "https://cp2.example.com")
        .unwrap();

    // Third enrollment — overwrites .bak with second
    let r3 = make_enroll_response(&Uuid::new_v4().to_string(), &project_id.to_string());
    store
        .save(project_id, &r3, "https://cp3.example.com")
        .unwrap();

    let proj_dir = dir.path().join(project_id.to_string());

    // .bak should contain r2's cert, not r1's
    let bak_cert = std::fs::read(proj_dir.join("client-cert.pem.bak")).unwrap();
    assert_eq!(bak_cert, r2.client_certificate);

    // Current should be r3
    let cred = store.load(project_id).unwrap();
    assert_eq!(cred.client_cert_pem, r3.client_certificate);
}

#[test]
fn load_all_returns_all_projects() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());

    let p1 = Uuid::new_v4();
    let p2 = Uuid::new_v4();

    store
        .save(
            p1,
            &make_enroll_response(&Uuid::new_v4().to_string(), &p1.to_string()),
            "https://a.com",
        )
        .unwrap();
    store
        .save(
            p2,
            &make_enroll_response(&Uuid::new_v4().to_string(), &p2.to_string()),
            "https://b.com",
        )
        .unwrap();

    let all = store.load_all();
    assert_eq!(all.len(), 2);

    let ids: Vec<Uuid> = all.iter().map(|c| c.metadata.project_id).collect();
    assert!(ids.contains(&p1));
    assert!(ids.contains(&p2));
}

#[test]
fn load_fails_on_missing_dir() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());
    let result = store.load(Uuid::new_v4());
    assert!(result.is_err());
}

#[test]
fn load_all_skips_corrupt_credentials() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());

    // Create a valid project
    let p1 = Uuid::new_v4();
    store
        .save(
            p1,
            &make_enroll_response(&Uuid::new_v4().to_string(), &p1.to_string()),
            "https://a.com",
        )
        .unwrap();

    // Create a corrupt project dir (valid UUID name but bad content)
    let p2 = Uuid::new_v4();
    let bad_dir = dir.path().join(p2.to_string());
    std::fs::create_dir_all(&bad_dir).unwrap();
    std::fs::write(bad_dir.join("enrollment.json"), b"not json").unwrap();

    // load_all should return only p1, skip the corrupt one
    let all = store.load_all();
    assert_eq!(all.len(), 1);
    assert_eq!(all[0].metadata.project_id, p1);
}

#[test]
fn load_all_ignores_non_uuid_directories() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());

    // Create a non-UUID directory
    std::fs::create_dir_all(dir.path().join("not-a-uuid")).unwrap();

    let all = store.load_all();
    assert!(all.is_empty());
}

#[test]
fn remove_deletes_project_directory() {
    let dir = tempfile::tempdir().unwrap();
    let store = CredentialStore::new(dir.path());
    let project_id = Uuid::new_v4();

    store
        .save(
            project_id,
            &make_enroll_response(&Uuid::new_v4().to_string(), &project_id.to_string()),
            "https://a.com",
        )
        .unwrap();

    assert!(dir.path().join(project_id.to_string()).exists());
    store.remove(project_id);
    assert!(!dir.path().join(project_id.to_string()).exists());
}

#[test]
fn expand_path_expands_tilde() {
    // Only meaningful on systems with HOME set
    if std::env::var("HOME").is_ok() {
        let path = expand_path(&PathBuf::from("~/test"));
        assert!(!path.to_string_lossy().starts_with("~/"));
    }
}

#[test]
fn expand_path_expands_braced_env_var() {
    std::env::set_var("_TEST_EXPAND_HOME", "/home/bas/app_abc123");
    let path = expand_path(&PathBuf::from("${_TEST_EXPAND_HOME}/credentials/node1"));
    assert_eq!(
        path,
        PathBuf::from("/home/bas/app_abc123/credentials/node1")
    );
    std::env::remove_var("_TEST_EXPAND_HOME");
}

#[test]
fn expand_path_expands_bare_env_var() {
    std::env::set_var("_TEST_EXPAND_DIR", "/opt/data");
    let path = expand_path(&PathBuf::from("$_TEST_EXPAND_DIR/creds"));
    assert_eq!(path, PathBuf::from("/opt/data/creds"));
    std::env::remove_var("_TEST_EXPAND_DIR");
}

#[test]
fn expand_path_multiple_vars() {
    std::env::set_var("_TEST_EXPAND_A", "/opt");
    std::env::set_var("_TEST_EXPAND_B", "data");
    let path = expand_path(&PathBuf::from("${_TEST_EXPAND_A}/${_TEST_EXPAND_B}/creds"));
    assert_eq!(path, PathBuf::from("/opt/data/creds"));
    std::env::remove_var("_TEST_EXPAND_A");
    std::env::remove_var("_TEST_EXPAND_B");
}

#[test]
fn expand_path_undefined_var_becomes_empty() {
    std::env::remove_var("_TEST_EXPAND_UNDEF");
    let path = expand_path(&PathBuf::from("${_TEST_EXPAND_UNDEF}/credentials"));
    assert_eq!(path, PathBuf::from("/credentials"));
}

#[test]
fn expand_path_no_vars_passthrough() {
    let path = expand_path(&PathBuf::from("/fixed/path/credentials"));
    assert_eq!(path, PathBuf::from("/fixed/path/credentials"));
}

#[test]
fn expand_path_malformed_empty_braces_left_as_is() {
    let path = expand_path(&PathBuf::from("${}/credentials"));
    assert_eq!(path, PathBuf::from("${}/credentials"));
}
