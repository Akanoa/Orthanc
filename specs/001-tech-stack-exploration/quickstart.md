# Quickstart: Tech Stack Exploration Skeleton

This guide explains how to build and run the proof-of-concept skeleton
produced by User Story 3.

## Prerequisites

- JVM 21+ (e.g., Eclipse Temurin, GraalVM)
- sbt 1.10+ (Scala build tool)
- PostgreSQL 16+ (for future features; not required for skeleton)

## Setup

```bash
# Clone the repository (if not already)
git clone <repo-url>
cd orthanc

# Verify JVM version
java -version
# Expected: openjdk version "21.x.x"

# Verify sbt
sbt --version
# Expected: sbt 1.10.x
```

## Build

```bash
# Compile the project
sbt compile

# Expected: success, no errors
```

## Run

```bash
# Start the skeleton server
sbt run

# Expected output:
# Server started on http://localhost:8080
```

## Test

```bash
# Run the test suite
sbt test

# Expected: all tests pass (minimum 1 health-check test)
```

## Health Check

With the server running:

```bash
curl http://localhost:8080/health

# Expected response:
# {"status": "ok"}
```

## Project Structure

```text
orthanc/
├── build.sbt              # Project dependencies and settings
├── project/
│   └── plugins.sbt        # sbt plugins
└── src/
    ├── main/
    │   └── scala/
    │       └── orthanc/
    │           └── Main.scala    # Health-check endpoint
    └── test/
        └── scala/
            └── orthanc/
                └── HealthCheckSpec.scala
```

## What This Validates

- Scala 3.5+ compiles and runs on JVM 21
- Pekko HTTP serves HTTP requests
- sbt resolves all dependencies correctly
- The basic project structure is sound

## Next Steps

After validating the skeleton:

1. Review the Technology Decision Records in `research.md`
2. Proceed to the next feature spec (node registration, agent
   management, or user authentication)
3. The skeleton structure will evolve as features are added

## Troubleshooting

**sbt resolution errors**: Ensure you have internet access and no
corporate proxy blocking Maven Central / Sonatype.

**JVM version mismatch**: The project requires JVM 21+. Check with
`java -version`. Use SDKMAN (`sdk install java 21.0.x-tem`) or
your preferred JVM manager.

**Port conflict**: If port 8080 is in use, the skeleton can be
configured via environment variable or application.conf (to be
added in the skeleton implementation).
