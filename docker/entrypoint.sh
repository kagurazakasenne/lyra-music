#!/bin/sh
# Lyra container entrypoint.
# Starts as root only long enough to make the SSD-backed /data volume writable
# for the unprivileged "lyra" user (host bind mounts may be created as root),
# then drops privileges permanently. The music volume is never touched here.
set -eu

DATA_DIR="${DATA_DIR:-/data}"
mkdir -p "$DATA_DIR/covers" "$DATA_DIR/transcodes"
chown -R lyra:lyra "$DATA_DIR" 2>/dev/null || true

exec su-exec lyra:lyra /usr/local/bin/lyra
