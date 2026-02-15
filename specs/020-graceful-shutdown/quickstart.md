# Quickstart Validation: Graceful Shutdown

## Validation Checklist

1. [ ] `sbt compile` succeeds with no errors
2. [ ] `sbt test` passes all tests (existing + new shutdown tests)
3. [ ] `sbt run` starts the service; `GET /health` returns `{"status":"healthy"}` with HTTP 200
4. [ ] Send SIGTERM (or Ctrl+C) while service is running; verify logs show "Shutting down..." with signal reason
5. [ ] Query `GET /health` during shutdown window; verify HTTP 503 with `{"status":"shutting_down"}`
6. [ ] Verify service exits with code 0 after shutdown completes
7. [ ] Verify service exits within configured timeout even when requests are in-flight
8. [ ] Send SIGTERM with no in-flight requests; verify service exits within 2 seconds
9. [ ] Verify `application.conf` contains `orthanc.shutdown.timeout = 30s` with env var override
10. [ ] HealthStatus enum contains `ShuttingDown` variant with proper serialization (`"shutting_down"`)
