# Contract: ChatTaskAssignment Extension

**Proto file**: `proto/orthanc/uruk/v1/uruk_chat.proto`
**Direction**: Control Plane → Node Agent (via bidirectional stream)

## Modified Message

### ChatTaskAssignment — add workspace_config

```protobuf
message ChatTaskAssignment {
  string task_id = 1;
  string conversation_id = 2;
  string provider_type = 3;
  string endpoint_url = 4;
  string api_key = 5;
  string model = 6;
  string system_prompt = 7;
  repeated ConversationMessage messages = 8;
  repeated string capability_whitelist = 9;

  // NEW: Git workspace configuration (optional)
  // Populated when the project has configured git repositories
  // and the capability_whitelist includes git_read
  optional orthanc.git.v1.WorkspaceConfig workspace_config = 10;
}
```

## Import Required

```protobuf
import "orthanc/git/v1/git_operations.proto";
```

## Control Plane Behavior

### When to populate `workspace_config`:

1. Check if `capability_whitelist` includes `git_read`
2. If yes, look up the project's primary repository from `project_repositories`
3. Build `WorkspaceConfig`:
   - `repository_url`: from `project_repositories.repository_url`
   - `branch`: "main" (default)
   - `commit_ref`: "" (use HEAD)
   - `clone_depth`: 1 (shallow clone for chat tasks)
   - `file_scope`: empty (no write restrictions for read-only)
4. If no repositories configured, leave `workspace_config` as None

### Node Agent Behavior

1. On receiving `ChatTaskAssignment`:
   - Store `workspace_config` in the task context
   - If `workspace_config` is Some and `git_read` is in whitelist:
     - Call `FetchProjectCredentials` to get credentials
     - Store credentials in the broker
2. On `git_read` capability invocation:
   - If workspace not provisioned → lazy clone using stored `workspace_config`
   - Read file from workspace via git2-rs
