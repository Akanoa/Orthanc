# Stage 1: grab the nginx binary from the official Debian image.
# SearXNG's Void Linux base already ships every shared library nginx
# needs (libpcre2-8, libssl3, libcrypto3, libz, libcrypt, glibc),
# so we only copy the binary itself.
FROM nginx:1.27-bookworm AS nginx-donor

# Stage 2: SearXNG + nginx auth proxy
FROM searxng/searxng:2026.2.23-4964d664f

# Move SearXNG to port 8888 so nginx can take 8080 for the auth proxy.
# Limit granian blocking threads to match small instances and cap
# concurrency via backpressure (suppresses the "too many threads" warning).
ENV GRANIAN_PORT=8888
ENV GRANIAN_BLOCKING_THREADS=1
ENV GRANIAN_BACKPRESSURE=1

# Copy nginx binary (all shared libs already present in Void base)
COPY --from=nginx-donor /usr/sbin/nginx /usr/sbin/nginx
RUN mkdir -p /var/log/nginx /var/cache/nginx /var/lib/nginx/tmp /run/nginx

# Copy nginx config template and entrypoint
COPY docker/searxng-nginx.conf.template /etc/nginx/nginx.conf.template
COPY docker/searxng-entrypoint.sh /usr/local/bin/searxng-entrypoint.sh
RUN chmod +x /usr/local/bin/searxng-entrypoint.sh

# Enable JSON output format and disable the built-in limiter.
# This overlay is merged with the default settings.yml by SearXNG.
COPY docker/searxng-settings.yml /etc/searxng/settings.yml
COPY docker/searxng-limiter.toml /etc/searxng/limiter.toml

# nginx listens on 8080 (external), SearXNG on 8888 (internal)
EXPOSE 8080

ENTRYPOINT ["/usr/local/bin/searxng-entrypoint.sh"]
