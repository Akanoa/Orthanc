# Quickstart: WebAuthn Feasibility PoC

**Feature**: 021-webauthn-multitenancy

## Prerequisites

- JDK 21+ (Eclipse Temurin recommended)
- sbt 1.10+
- PostgreSQL 16+ running locally
- A WebAuthn-capable browser (Chrome, Firefox, Safari, Edge)

## Database Setup

```bash
# Create the database
createdb orthanc

# Or via psql
psql -c "CREATE DATABASE orthanc;"
```

Flyway will run migrations automatically on application startup.

## Configuration

Default config works for local development. Override via environment variables if needed:

```bash
# Database (defaults to localhost:5432/orthanc)
export ORTHANC_DB_URL="jdbc:postgresql://localhost:5432/orthanc"
export ORTHANC_DB_USER="postgres"
export ORTHANC_DB_PASSWORD="postgres"

# WebAuthn (defaults to localhost:8080)
export ORTHANC_WEBAUTHN_RP_ID="localhost"
export ORTHANC_WEBAUTHN_ORIGIN="http://localhost:8080"

# HTTP server (defaults to 0.0.0.0:8080)
export ORTHANC_HTTP_HOST="0.0.0.0"
export ORTHANC_HTTP_PORT="8080"
```

## Run

```bash
cd control-plane
sbt run
```

The server starts on `http://localhost:8080`.

## Test the WebAuthn Flow

1. Open `http://localhost:8080/` in your browser
2. Click **Register** — your browser/OS will prompt you to create a passkey
3. Complete the biometric/PIN prompt
4. You are now authenticated — the page shows your identity ID
5. Click **Sign out**
6. Click **Sign in** — your browser prompts you to use an existing passkey
7. Complete the prompt — you are authenticated again with the same identity

## API Endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/webauthn/register/begin` | None | Start registration ceremony |
| POST | `/webauthn/register/finish` | None | Complete registration ceremony |
| POST | `/webauthn/authenticate/begin` | None | Start authentication ceremony |
| POST | `/webauthn/authenticate/finish` | None | Complete authentication ceremony |
| GET | `/session` | Session cookie | Get current session info |
| POST | `/session/logout` | Session cookie | Invalidate session |
| GET | `/health` | None | Health check |
| GET | `/version` | None | Build info |
| GET | `/docs` | None | Swagger UI |

## Run Tests

```bash
cd control-plane
sbt test
```
