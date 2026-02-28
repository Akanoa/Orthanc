# Browserless headless Chrome for JS rendering in web_fetch capability.
#
# Build:
#   docker build -f docker/browserless.Dockerfile -t orthanc-browserless .
#
# Run (default port 3000):
#   docker run -d -p 3000:3000 orthanc-browserless
#
# Run on custom port:
#   docker run -d -e PORT=8080 -p 8080:8080 orthanc-browserless
#
# Run with token authentication:
#   TOKEN=$(openssl rand -hex 32)
#   docker run -d -e TOKEN=$TOKEN -p 3000:3000 orthanc-browserless
#
# Then configure the node-agent:
#   BROWSERLESS_URL=http://localhost:3000
#   BROWSERLESS_TOKEN=$TOKEN  # must match TOKEN

FROM ghcr.io/browserless/chromium:latest

ENV PORT=3000
ENV MAX_CONCURRENT_SESSIONS=5
ENV TIMEOUT=30000
# TOKEN is intentionally NOT set here — pass it at runtime via:
#   docker run -e TOKEN=my-secret ...

EXPOSE ${PORT}
