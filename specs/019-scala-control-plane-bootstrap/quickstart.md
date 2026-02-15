# Quickstart: Scala Control-Plane Bootstrap

## Prerequisites

- JDK 21 (Eclipse Temurin recommended)
- sbt 1.12+ installed ([download](https://www.scala-sbt.org/download.html))

## Build

```bash
cd control-plane
sbt compile
```

Expected: compilation completes with no errors.

## Run Tests

```bash
cd control-plane
sbt test
```

Expected: all endpoint tests pass (HealthEndpointSpec, VersionEndpointSpec).

## Run the Application

```bash
cd control-plane
sbt run
```

Expected output:
```
[INFO] Orthanc control-plane started on http://0.0.0.0:8080
```

## Verify Endpoints

### Health Check

```bash
curl http://localhost:8080/health
```

Expected response:
```json
{
  "status": "healthy",
  "serviceName": "orthanc-control-plane",
  "version": "0.1.0"
}
```

### Version Info

```bash
curl http://localhost:8080/version
```

Expected response:
```json
{
  "version": "0.1.0",
  "buildTimestamp": "2026-02-15T12:00:00Z",
  "scalaVersion": "3.3.7",
  "sbtVersion": "1.12.3",
  "jvmVersion": "21.0.6"
}
```

### API Documentation

Open in browser: [http://localhost:8080/docs](http://localhost:8080/docs)

Expected: Swagger UI showing all available endpoints.

## Configuration

Default configuration is in `src/main/resources/application.conf`.

Override the HTTP port:
```bash
# Via environment variable
ORTHANC_HTTP_PORT=9090 sbt run

# Via system property
sbt -Dorthanc.http.port=9090 run
```

## Package for Deployment

```bash
cd control-plane
sbt stage
```

The runnable distribution is created in `target/universal/stage/`. Start it with:

```bash
target/universal/stage/bin/orthanc-control-plane
```

## Validation Checklist

1. [ ] `sbt compile` succeeds with no errors
2. [ ] `sbt test` passes all tests
3. [ ] `sbt run` starts and logs the listening address
4. [ ] `GET /health` returns 200 with health status JSON
5. [ ] `GET /version` returns 200 with build info JSON
6. [ ] `GET /docs` shows Swagger UI with both endpoints
7. [ ] `GET /nonexistent` returns 404 with error JSON
8. [ ] Custom port override works via env var or system property
9. [ ] `sbt stage` produces a runnable distribution
