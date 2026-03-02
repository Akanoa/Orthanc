# Contract: Askpass IPC Protocol

**Transport**: Unix domain socket (Linux) / Named pipe (Windows)
**Direction**: orthanc-askpass helper → Credential Broker (node agent)

## Socket/Pipe Path

- **Linux**: `/tmp/orthanc-cred-{uruk_id}` (permissions `0600`)
- **Windows**: `\\.\pipe\orthanc-cred-{uruk_id}`

The `uruk_id` is a UUID, making the path unpredictable.

## Protocol

Simple line-based, synchronous request-response:

### Request (askpass → broker)

```
<type>\t<url>\n
```

- `type`: `username` or `password`
- `url`: Repository URL extracted from git's prompt

### Response (broker → askpass)

```
<value>\n
```

- `value`: The username or password/token

### Error Response

```
ERROR\t<message>\n
```

- Causes the askpass helper to exit with code 1
- Git interprets this as "no credentials available"

## Git Prompt Parsing

Git invokes `GIT_ASKPASS` with a single argument:
- `"Username for 'https://gitlab.com': "` → type=username, url=https://gitlab.com
- `"Password for 'https://user@gitlab.com': "` → type=password, url=https://gitlab.com

The askpass helper extracts the URL from between single quotes and determines the type from the prefix.

## Broker URL Matching

The broker uses **longest-prefix match** on the URL:
1. Normalize: strip trailing slashes, lowercase the host
2. For each stored credential whose `repository_url` is a prefix of the request URL, select the longest match
3. Return the matched credential's username or token
4. If no match: return `ERROR\tno credentials configured for this repository\n`

## Environment Variables

Set on each `git` process command (NOT in Uruk global env):

| Variable | Value | Purpose |
|----------|-------|---------|
| `GIT_ASKPASS` | Path to `orthanc-askpass` binary | Credential helper |
| `ORTHANC_CRED_SOCKET` | IPC path for this Uruk | Broker endpoint |
| `GIT_TRACE` | `0` | Suppress credential logging |
| `GIT_TERMINAL_PROMPT` | `0` | Prevent interactive prompts |
