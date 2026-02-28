#!/bin/sh
set -e

# Map SEARXNG_SECRET_KEY to BEARER_SECRET for nginx template
BEARER_SECRET="${SEARXNG_SECRET_KEY:-}"

# Generate nginx config from template (sed instead of envsubst — not
# available on the Void Linux base image).
sed "s|\${BEARER_SECRET}|${BEARER_SECRET}|g" \
    /etc/nginx/nginx.conf.template > /etc/nginx/nginx.conf

if [ -z "$BEARER_SECRET" ]; then
    echo "WARNING: No SEARXNG_SECRET_KEY set — authentication disabled (open access)"
fi

# Generate a random secret_key for SearXNG's CSRF / session protection.
# The upstream entrypoint only does this when settings.yml doesn't exist,
# but we pre-copy our overlay so we must patch it ourselves.
SEARXNG_INTERNAL_SECRET=$(head -c 24 /dev/urandom | base64 | tr -dc 'a-zA-Z0-9')
sed -i "s|ultrasecretkey|${SEARXNG_INTERNAL_SECRET}|g" /etc/searxng/settings.yml 2>/dev/null || true

# Start nginx in background
nginx

# Delegate to the official SearXNG entrypoint
exec /usr/local/searxng/entrypoint.sh
