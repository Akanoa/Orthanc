#!/bin/sh
set -e

# Map SEARXNG_SECRET_KEY to BEARER_SECRET for nginx template
export BEARER_SECRET="${SEARXNG_SECRET_KEY:-}"

# Generate nginx config from template (only substitute BEARER_SECRET)
envsubst '${BEARER_SECRET}' < /etc/nginx/nginx.conf.template > /etc/nginx/nginx.conf

if [ -z "$BEARER_SECRET" ]; then
    echo "WARNING: No SEARXNG_SECRET_KEY set — authentication disabled (open access)"
fi

# Start nginx in background
nginx

# Delegate to the official SearXNG entrypoint
exec /usr/local/searxng/dockerfiles/docker-entrypoint.sh
