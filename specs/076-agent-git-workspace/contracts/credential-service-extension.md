# Contract: CredentialService Extension (Pull Model)

**Proto file**: `proto/orthanc/git/v1/git_operations.proto`
**Direction**: Node Agent → Control Plane (pull)
**Transport**: Existing mTLS gRPC channel (port 4040)

## New RPC

Add to existing `CredentialService`:

```protobuf
service CredentialService {
  // Existing RPCs (push direction, retained for future bidirectional streaming)
  rpc ProvisionCredentials(ProvisionCredentialsRequest) returns (ProvisionCredentialsResponse);
  rpc RenewCredentials(RenewCredentialsRequest) returns (RenewCredentialsResponse);
  rpc RevokeCredentials(RevokeCredentialsRequest) returns (RevokeCredentialsResponse);

  // NEW: Pull direction — node agent requests credentials from control plane
  rpc FetchProjectCredentials(FetchProjectCredentialsRequest) returns (FetchProjectCredentialsResponse);
}
```

## New Messages

```protobuf
message FetchProjectCredentialsRequest {
  string project_id = 1;     // Project to fetch credentials for
  string node_id = 2;        // Requesting node (validated against mTLS cert)
  string task_id = 3;        // Task correlation
  uint64 fencing_token = 4;  // Current fencing token
}

message FetchProjectCredentialsResponse {
  repeated RepositoryCredential credentials = 1;
  string error = 2;          // Non-empty on failure
}

message RepositoryCredential {
  string repository_id = 1;    // UUID from project_repositories.id
  string repository_url = 2;   // Git URL
  string label = 3;            // Human-readable label
  string default_branch = 4;   // Default branch (e.g., "main")
  oneof credential {
    GitHttpsCredential https = 5;
    GitSshCredential ssh = 6;
  }
}
```

## Modified Messages

### RenewCredentialsRequest — add repository_url

```protobuf
message RenewCredentialsRequest {
  string uruk_id = 1;
  string task_id = 2;
  uint64 fencing_token = 3;
  string repository_url = 4;  // NEW: which repo's credential to renew
}
```

## Control Plane Implementation

### Handler: `CredentialServiceImpl`

**Endpoint**: `FetchProjectCredentials`

1. Extract `project_id` from request
2. Validate node identity against mTLS peer certificate (`x-peer-project-id` must match)
3. Query `project_repositories` for all repositories with matching `project_id`
4. For each repository:
   a. Decrypt credentials via `EncryptionService`
   b. Build `RepositoryCredential` with URL, label, default_branch, and decrypted credential
5. Return `FetchProjectCredentialsResponse` with all credentials

**Endpoint**: `RenewCredentials`

1. Validate fencing token and node identity
2. Look up repository by `repository_url` in `project_repositories`
3. Decrypt fresh credentials
4. Return `RenewCredentialsResponse` with fresh credential

### Error Cases

| Condition | Response |
|-----------|----------|
| Invalid project_id | error = "project not found" |
| mTLS project mismatch | error = "unauthorized" |
| No repositories configured | credentials = [] (empty, no error) |
| Decryption failure | error = "credential decryption failed" |
| Fencing token mismatch | error = "fencing token mismatch" |

### Security

- mTLS validates the node is enrolled for the requested project
- Decrypted credentials are never logged (sensitive field handling)
- Response travels over the existing mTLS channel (encrypted in transit)
- Node agent stores credentials only in memory (never disk)
