# Capability JSON Schemas: Agent Git Write

**Feature**: 077-agent-git-write | **Date**: 2026-03-02

These are the tool-calling contracts exposed to the AI agent. They define the input/output shapes for each capability.

## file_write

**Permission**: `file_write`

### Input Schema
```json
{
  "type": "object",
  "properties": {
    "path": {
      "type": "string",
      "description": "File path relative to workspace root (e.g., 'src/auth/login.rs'). Parent directories created automatically."
    },
    "content": {
      "type": "string",
      "description": "Complete file content as UTF-8 string."
    },
    "encoding": {
      "type": "string",
      "enum": ["utf-8", "base64"],
      "description": "Content encoding. Use 'base64' for binary files. Default: 'utf-8'.",
      "default": "utf-8"
    }
  },
  "required": ["path", "content"]
}
```

### Output Schema
```json
{
  "type": "object",
  "properties": {
    "written_path": {
      "type": "string",
      "description": "Absolute path where the file was written."
    },
    "bytes_written": {
      "type": "integer",
      "description": "Number of bytes written."
    }
  },
  "required": ["written_path", "bytes_written"]
}
```

### Error Responses
- `InvalidInput`: Path fails FileScope validation or path traversal detected
- `Permanent`: Workspace not provisioned, disk full, I/O error

---

## git_commit

**Permission**: `git_commit`

### Input Schema
```json
{
  "type": "object",
  "properties": {
    "files": {
      "type": "array",
      "items": { "type": "string" },
      "minItems": 1,
      "description": "File paths to stage, relative to repository root. All must be within allowed FileScope."
    },
    "message": {
      "type": "string",
      "minLength": 1,
      "description": "Commit message summary. Auto-prefixed with '[orthanc]' and appended with task metadata."
    }
  },
  "required": ["files", "message"]
}
```

### Output Schema
```json
{
  "type": "object",
  "properties": {
    "sha": {
      "type": "string",
      "description": "SHA-1 hash of the created commit."
    },
    "branch": {
      "type": "string",
      "description": "Branch the commit was pushed to."
    },
    "was_rebased": {
      "type": "boolean",
      "description": "True if the commit was rebased before push due to remote divergence."
    }
  },
  "required": ["sha", "branch"]
}
```

### Error Responses
- `InvalidInput`: No files, empty message, FileScope violation (any file out of scope → entire commit rejected)
- `Permanent`: Rebase conflict (includes `conflict_files` list), push failed after max retries, workspace not ready
- `Transient`: Network error during push (retried internally; only surfaced if all retries exhausted)

---

## git_create_branch

**Permission**: `create_branch`

### Input Schema
```json
{
  "type": "object",
  "properties": {
    "branch_name": {
      "type": "string",
      "minLength": 1,
      "description": "Name for the new branch (e.g., 'feat/add-login-page'). Must follow project naming convention."
    },
    "from_ref": {
      "type": "string",
      "description": "Base ref to create branch from. Defaults to current HEAD.",
      "default": "HEAD"
    }
  },
  "required": ["branch_name"]
}
```

### Output Schema
```json
{
  "type": "object",
  "properties": {
    "branch": {
      "type": "string",
      "description": "Name of the created branch."
    },
    "base_sha": {
      "type": "string",
      "description": "SHA of the commit the branch was created from."
    }
  },
  "required": ["branch", "base_sha"]
}
```

### Error Responses
- `InvalidInput`: Branch name violates naming convention, branch already exists
- `Permanent`: Push to remote failed, workspace not ready

---

## Proto Contract Change

### ChatTaskAssignment (field 11 addition)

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
  optional orthanc.git.v1.WorkspaceConfig workspace_config = 10;
  string agent_role = 11;  // NEW
}
```

No breaking change — proto3 additive field.
