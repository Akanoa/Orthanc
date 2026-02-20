# Quickstart: Project Git Repository Credentials

## Prerequisites

- Running control-plane with `ORTHANC_ENCRYPTION_KEY` env var set (Base64-encoded 256-bit key)
- An active project in a tenant
- Authenticated session (session cookie)

## Generate an Encryption Key

```bash
# Generate a random 256-bit key, Base64-encoded
openssl rand -base64 32
# Example output: K7gNU3sdo+OL0wNhqoVWhr3g6s1xYv72ol/pe/Unols=
```

Set as environment variable:
```bash
export ORTHANC_ENCRYPTION_KEY="K7gNU3sdo+OL0wNhqoVWhr3g6s1xYv72ol/pe/Unols="
```

## Scenario 1: Add an HTTPS Repository

```bash
curl -X POST http://localhost:8080/api/v1/projects/{project_id}/repositories \
  -H "Content-Type: application/json" \
  -b "session=<cookie>" \
  -d '{
    "label": "main",
    "repository_url": "https://gitlab.com/org/repo.git",
    "credential_type": "HTTPS",
    "username": "deploy-token",
    "token": "glpat-xxxxxxxxxxxxxxxxxxxx"
  }'
```

Response (201):
```json
{
  "id": "...",
  "project_id": "...",
  "label": "main",
  "repository_url": "https://gitlab.com/org/repo.git",
  "credential_type": "HTTPS",
  "username": "deploy-token",
  "ssh_key_fingerprint": null,
  "created_at": "...",
  "updated_at": "..."
}
```

Note: The `token` is never returned in any response.

## Scenario 2: Add an SSH Repository

```bash
curl -X POST http://localhost:8080/api/v1/projects/{project_id}/repositories \
  -H "Content-Type: application/json" \
  -b "session=<cookie>" \
  -d '{
    "label": "config",
    "repository_url": "git@gitlab.com:org/config-repo.git",
    "credential_type": "SSH",
    "private_key": "-----BEGIN OPENSSH PRIVATE KEY-----\n...\n-----END OPENSSH PRIVATE KEY-----",
    "passphrase": "optional-passphrase"
  }'
```

Response includes `ssh_key_fingerprint` instead of `username`.

## Scenario 3: List Repositories

```bash
curl http://localhost:8080/api/v1/projects/{project_id}/repositories \
  -b "session=<cookie>"
```

Response (200):
```json
[
  {
    "id": "...",
    "label": "main",
    "repository_url": "https://gitlab.com/org/repo.git",
    "credential_type": "HTTPS",
    "username": "deploy-token",
    "ssh_key_fingerprint": null,
    "created_at": "...",
    "updated_at": "..."
  },
  {
    "id": "...",
    "label": "config",
    "repository_url": "git@gitlab.com:org/config-repo.git",
    "credential_type": "SSH",
    "username": null,
    "ssh_key_fingerprint": "SHA256:abc123...",
    "created_at": "...",
    "updated_at": "..."
  }
]
```

## Scenario 4: Test Connection

```bash
curl -X POST http://localhost:8080/api/v1/projects/{project_id}/repositories/{repo_id}/test-connection \
  -b "session=<cookie>"
```

Response (200):
```json
{
  "success": true,
  "message": "Successfully connected to remote repository"
}
```

## Scenario 5: Update Repository Credentials

```bash
curl -X PUT http://localhost:8080/api/v1/projects/{project_id}/repositories/{repo_id} \
  -H "Content-Type: application/json" \
  -b "session=<cookie>" \
  -d '{
    "label": "main",
    "repository_url": "https://gitlab.com/org/repo.git",
    "credential_type": "HTTPS",
    "username": "new-deploy-token",
    "token": "glpat-yyyyyyyyyyyyyyyyyyyy"
  }'
```

## Scenario 6: Remove a Repository

```bash
curl -X DELETE http://localhost:8080/api/v1/projects/{project_id}/repositories/{repo_id} \
  -b "session=<cookie>"
```

Response: 204 No Content
