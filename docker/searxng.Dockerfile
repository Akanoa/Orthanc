FROM searxng/searxng:2026.2.23-4964d664f

# Install nginx for the auth reverse proxy
RUN apk add --no-cache nginx

# Copy nginx config template and entrypoint
COPY docker/searxng-nginx.conf.template /etc/nginx/nginx.conf.template
COPY docker/searxng-entrypoint.sh /usr/local/bin/searxng-entrypoint.sh
RUN chmod +x /usr/local/bin/searxng-entrypoint.sh

# Enable JSON output format and disable the built-in limiter.
# This overlay is merged with the default settings.yml by SearXNG.
RUN echo "\
use_default_settings: true\n\
server:\n\
  limiter: false\n\
  image_proxy: false\n\
search:\n\
  formats:\n\
    - html\n\
    - json\n\
" > /etc/searxng/settings.yml

# nginx listens on 8080 (external), SearXNG on 8888 (internal)
EXPOSE 8080

ENTRYPOINT ["/usr/local/bin/searxng-entrypoint.sh"]
