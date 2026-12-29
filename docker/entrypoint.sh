#!/bin/sh
# Vega container entrypoint.
# Starts as root only long enough to make the SSD-backed /data volume writable
# for the unprivileged "vega" user (host bind mounts may be created as root),
# then drops privileges permanently. Media volumes are never modified here.
set -eu

DATA_DIR="${DATA_DIR:-/data}"
mkdir -p "$DATA_DIR" "$DATA_DIR/images" "$DATA_DIR/transcodes" "$DATA_DIR/hotcache" \
    "$DATA_DIR/subtitles" "$DATA_DIR/subcache" "$DATA_DIR/tls"
chown -R vega:vega "$DATA_DIR" 2>/dev/null || true

exec su-exec vega:vega /usr/local/bin/vega
