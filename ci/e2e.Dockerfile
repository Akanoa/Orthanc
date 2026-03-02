# E2E test image for GitLab CI.
#
# Contains all system-level dependencies for both e2e:webauthn and
# e2e:enrollment jobs: JDK 21, Node.js, sbt, Playwright + Chromium,
# Rust toolchain, protobuf-compiler, postgresql-client, curl, git.
#
# When to rebuild:
#   - Playwright version bump in e2e/package.json (update PLAYWRIGHT_VERSION below)
#   - New system dependency needed by e2e tests
#   - sbt version bump (update SBT_VERSION below)
#
# How it works:
#   The build-e2e-image CI job rebuilds and pushes this image automatically
#   whenever ci/e2e.Dockerfile is modified (via rules:changes in .gitlab-ci.yml).
#   Both e2e jobs reference $CI_REGISTRY_IMAGE/e2e:latest.

FROM eclipse-temurin:21-jdk-noble

ARG SBT_VERSION=1.10.7
ARG PLAYWRIGHT_VERSION=1.58.2

# System packages: Node.js 20.x LTS, npm, postgresql-client, curl, git,
# protobuf-compiler + libprotobuf-dev (well-known .proto types),
# build-essential (C linker for Rust crates with build scripts)
RUN apt-get update -qq \
    && apt-get install -y -qq --no-install-recommends \
       curl git ca-certificates gnupg \
       postgresql-client \
       protobuf-compiler libprotobuf-dev \
       build-essential pkg-config libssl-dev \
    && mkdir -p /etc/apt/keyrings \
    && curl -fsSL https://deb.nodesource.com/gpgkey/nodesource-repo.gpg.key \
       | gpg --dearmor -o /etc/apt/keyrings/nodesource.gpg \
    && echo "deb [signed-by=/etc/apt/keyrings/nodesource.gpg] https://deb.nodesource.com/node_20.x nodistro main" \
       > /etc/apt/sources.list.d/nodesource.list \
    && apt-get update -qq \
    && apt-get install -y -qq --no-install-recommends nodejs \
    && apt-get clean && rm -rf /var/lib/apt/lists/*

# sbt (installed via tarball — no apt package exists)
RUN curl -fSL "https://github.com/sbt/sbt/releases/download/v${SBT_VERSION}/sbt-${SBT_VERSION}.tgz" \
    | tar xz -C /usr/local \
    && ln -s /usr/local/sbt/bin/sbt /usr/local/bin/sbt \
    && sbt --version

# Playwright + Chromium with OS dependencies
RUN npm install -g playwright@${PLAYWRIGHT_VERSION} \
    && npx playwright install --with-deps chromium

# Rust stable toolchain via rustup
RUN curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y --default-toolchain stable
ENV PATH="/root/.cargo/bin:${PATH}"
RUN rustc --version && cargo --version
