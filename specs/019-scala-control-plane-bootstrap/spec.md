# Feature Specification: Scala Control-Plane Bootstrap

**Feature Branch**: `019-scala-control-plane-bootstrap`  
**Created**: 2026-02-15  
**Status**: Draft  
**Input**: User description: "We can now bootstrap the scala control-plane with a basic Rest API following the choosen technologic stack"

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Build and Run the Control Plane (Priority: P1)

As a developer, I want to build the control-plane project from source and start it locally so that I can verify the project skeleton compiles, starts, and is ready for further feature development.

**Why this priority**: Without a buildable, runnable project, no other feature can be developed. This is the foundational prerequisite for all control-plane work.

**Independent Test**: Run the build command from the project root and start the application. The process starts without errors and becomes ready to accept requests.

**Acceptance Scenarios**:

1. **Given** a fresh clone of the repository, **When** I run the build command, **Then** the project compiles without errors and all dependencies are resolved.
2. **Given** a successfully built project, **When** I start the control-plane application, **Then** it starts up and logs a message indicating it is ready and listening for connections.
3. **Given** the application is running, **When** I stop it gracefully, **Then** it shuts down cleanly with no errors or resource leaks.

---

### User Story 2 - Health Check Endpoint (Priority: P1)

As an operator, I want a health check endpoint so that I can verify the control plane is alive and responding to requests, and so that monitoring tools and load balancers can probe the service.

**Why this priority**: A health endpoint is the simplest possible REST endpoint and proves the entire HTTP stack is wired correctly from routing through serialization. It is also required for any deployment or CI readiness check.

**Independent Test**: Send a request to the health endpoint and verify a successful response with status information.

**Acceptance Scenarios**:

1. **Given** the control plane is running, **When** I request the health endpoint, **Then** I receive a successful response indicating the service is healthy.
2. **Given** the control plane is running, **When** I request the health endpoint, **Then** the response includes the service name and version.
3. **Given** the control plane has just started, **When** I request the health endpoint before all subsystems are ready, **Then** I receive a response indicating the service is starting but not yet fully ready. *(Note: For this bootstrap, the service transitions to `healthy` immediately upon HTTP bind. The `starting` state is modeled in the data type for future subsystem readiness checks but is not exercised until subsystems exist.)*

---

### User Story 3 - API Documentation (Priority: P2)

As a developer integrating with the control plane, I want auto-generated API documentation available so that I can discover available endpoints, their expected inputs, and their outputs without reading source code.

**Why this priority**: Self-documenting APIs reduce onboarding friction and prevent integration errors. Generating documentation from typed endpoint definitions ensures docs stay in sync with code.

**Independent Test**: Access the documentation endpoint in a browser and see the interactive API documentation listing all available endpoints.

**Acceptance Scenarios**:

1. **Given** the control plane is running, **When** I navigate to the documentation URL, **Then** I see interactive API documentation listing all available endpoints.
2. **Given** a new endpoint is added to the control plane, **When** the project is rebuilt, **Then** the documentation automatically reflects the new endpoint without manual documentation effort.

---

### User Story 4 - Version and Info Endpoint (Priority: P2)

As an operator, I want a version/info endpoint so that I can identify which build of the control plane is deployed in each environment.

**Why this priority**: Version identification is critical for debugging production issues and validating deployments. It also serves as a second REST endpoint to validate the routing and serialization layer beyond the health check.

**Independent Test**: Request the version endpoint and verify it returns build metadata.

**Acceptance Scenarios**:

1. **Given** the control plane is running, **When** I request the version endpoint, **Then** I receive the application version, build timestamp, and runtime version.
2. **Given** two different builds of the control plane, **When** I request the version endpoint on each, **Then** the responses differ in version or build timestamp.

---

### User Story 5 - Structured Logging (Priority: P2)

As an operator, I want the control plane to produce structured log output so that I can ingest logs into centralized logging systems and filter by severity, component, or request.

**Why this priority**: Structured logging is essential for debugging and operations from day one. Retrofitting it later is costly because it requires touching every log statement.

**Independent Test**: Start the application and observe that log output is structured (machine-parseable) with severity levels, timestamps, and component identifiers.

**Acceptance Scenarios**:

1. **Given** the control plane is starting, **When** I observe the log output, **Then** each log entry includes a timestamp, severity level, and source component.
2. **Given** the control plane is running, **When** a request is processed, **Then** a log entry is emitted with the request path, response status, and duration.
3. **Given** a configurable log level, **When** I set the level to a higher severity, **Then** lower-severity messages are suppressed.

---

### User Story 6 - Configuration Management (Priority: P3)

As an operator, I want to configure the control plane through external configuration (files and environment variables) so that I can deploy the same build artifact to different environments with different settings.

**Why this priority**: Externalized configuration is a 12-factor app fundamental, but it can use sensible defaults for local development initially.

**Independent Test**: Start the application with a custom port via configuration override and verify it listens on that port.

**Acceptance Scenarios**:

1. **Given** a default configuration, **When** I start the application without any overrides, **Then** it starts with sensible defaults (standard port, local settings).
2. **Given** an environment variable overriding the listening port, **When** I start the application, **Then** it listens on the overridden port.
3. **Given** a configuration file with custom settings, **When** I start the application pointing to that file, **Then** it uses the settings from the file.

---

### Edge Cases

- What happens when the configured port is already in use? The application should fail fast with a clear error message indicating the port conflict.
- What happens when the application is started with an invalid or missing configuration file path? The application should fail fast with a clear error message.
- What happens when a request is made to an undefined route? The application should return a standard "not found" response.
- What happens when an internal error occurs during request processing? The application should return an appropriate error response without leaking internal details.

## Requirements *(mandatory)*

### Functional Requirements

- **FR-001**: System MUST compile and build from source using a single build command from the project root.
- **FR-002**: System MUST start and listen for HTTP requests on a configurable port.
- **FR-003**: System MUST expose a health check endpoint that returns the service health status, name, and version.
- **FR-004**: System MUST expose a version/info endpoint that returns the application version, build timestamp, and runtime version.
- **FR-005**: System MUST auto-generate interactive API documentation from typed endpoint definitions, accessible at a dedicated URL.
- **FR-006**: System MUST produce structured log output with timestamps, severity levels, and source components.
- **FR-007**: System MUST log each request with path, response status, and processing duration.
- **FR-008**: System MUST support configuration via files with environment variable overrides.
- **FR-009**: System MUST shut down gracefully, completing in-flight requests before stopping.
- **FR-010**: System MUST return a standard error response for undefined routes (not found) and internal errors, without leaking internal details.
- **FR-011**: System MUST include a working test suite that validates the health and version endpoints.
- **FR-012**: System MUST produce a runnable artifact (fat JAR or equivalent) for deployment.

### Key Entities

- **ServiceHealth**: Represents the current health state of the control plane — status (healthy, degraded, starting), service name, version.
- **BuildInfo**: Metadata about the running build — version string, build timestamp, runtime version.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: A developer can clone the repository and build the control-plane project with a single command, completing in under 5 minutes on a standard workstation (first build with dependency download).
- **SC-002**: The control plane starts and responds to health check requests within 5 seconds of launch.
- **SC-003**: All REST endpoints return responses in under 100 milliseconds under no-load conditions.
- **SC-004**: Interactive API documentation is accessible and lists all defined endpoints without manual authoring.
- **SC-005**: The test suite passes with 100% of endpoint tests green on every build.
- **SC-006**: The application can be configured for different environments without rebuilding the artifact.

## Security Considerations

- Health and version endpoints expose no sensitive data (service name, version, health status). No secrets, credentials, or user data are handled.
- Error responses MUST NOT leak internal details (stack traces, file paths, internal hostnames).
- No authentication is required for this bootstrap. When the authentication layer is added (follow-up feature), these operational endpoints will need to be reviewed for access control policy (public vs. authenticated).
- No inter-node communication exists in this bootstrap; TLS requirements apply only to follow-up features involving cluster formation or gRPC.

## Assumptions

- The project repository already contains Protobuf definitions in `proto/orthanc/` that will be consumed by the build but are not modified by this feature.
- A local development environment with the required runtime (JVM 21) is available.
- No database connectivity is required for this bootstrap — persistence layer integration is a follow-up feature.
- No authentication is required for the health and version endpoints — authentication integration is a follow-up feature.
- The control-plane bootstrap focuses on REST API readiness; cluster formation and gRPC services are follow-up features.

## Scope Boundaries

### In Scope

- Project build configuration and dependency management
- Application entry point and lifecycle (start, run, shutdown)
- Health check and version REST endpoints
- Auto-generated API documentation
- Structured logging setup
- Externalized configuration
- Basic test suite for the REST endpoints
- Runnable artifact packaging

### Out of Scope

- Database connectivity or schema migrations (follow-up feature)
- Authentication and authorization (follow-up feature)
- gRPC service endpoints (follow-up feature)
- Cluster formation or distributed features (follow-up feature)
- Protobuf code generation integration (follow-up feature, proto files exist but are not yet compiled into the Scala build)
- CI/CD pipeline for the Scala build (follow-up feature)
- Frontend or UI of any kind
