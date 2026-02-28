# Browserless headless Chrome for JS rendering in web_fetch capability.
#
# Build:
#   docker build -f docker/browserless.Dockerfile -t orthanc-browserless .
#
# Run:
#   docker run -d -p 3000:3000 orthanc-browserless
#
# Then configure the node-agent:
#   BROWSERLESS_URL=http://localhost:3000
#   BROWSERLESS_TOKEN=<optional>

FROM ghcr.io/browserless/chromium:latest

ENV MAX_CONCURRENT_SESSIONS=5
ENV TIMEOUT=30000
