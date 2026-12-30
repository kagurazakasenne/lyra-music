# ---------------------------------------------------------------------------
# Stage 1 — build the React frontend
# ---------------------------------------------------------------------------
FROM node:22-alpine AS frontend
WORKDIR /src/web

COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund

COPY web/ ./
RUN npm run build

# ---------------------------------------------------------------------------
# Stage 2 — compile the Go backend with the SPA embedded
# ---------------------------------------------------------------------------
FROM golang:1.26-alpine AS backend
WORKDIR /src

ARG GOPROXY=https://proxy.golang.org,direct
ENV CGO_ENABLED=0 GOOS=linux GOPROXY=${GOPROXY}

COPY go.mod go.sum ./
RUN go mod download

COPY cmd ./cmd
COPY internal ./internal
COPY --from=frontend /src/web/dist ./internal/web/dist

# -trimpath + -s -w keeps the binary small; pure-Go SQLite means no libc needed.
RUN go build -trimpath -ldflags="-s -w" -o /out/lyra ./cmd/lyra

# ---------------------------------------------------------------------------
# Stage 3 — minimal runtime (Alpine + FFmpeg, no shell tooling beyond busybox)
# ---------------------------------------------------------------------------
FROM alpine:3.22

ARG VERSION=1.2.0

LABEL org.opencontainers.image.title="Lyra" \
      org.opencontainers.image.description="Quiet, beautiful home music library for fnOS / NAS" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.license="MIT"

# ffmpeg/ffprobe: probing + on-demand transcoding of non-browser formats.
# tini: PID 1 that reaps zombie ffmpeg children. su-exec: drop root after chown.
RUN apk add --no-cache ffmpeg ca-certificates tzdata tini su-exec \
    && rm -rf /var/cache/apk/* /tmp/* \
    && addgroup -S -g 1000 lyra \
    && adduser -S -D -H -u 1000 -G lyra -h /nonexistent -s /sbin/nologin lyra \
    && mkdir -p /data /music \
    && chown lyra:lyra /data

COPY --from=backend /out/lyra /usr/local/bin/lyra
COPY docker/entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod 0755 /usr/local/bin/entrypoint.sh

# Sensible defaults. Override in docker-compose / fnOS UI as needed.
ENV LYRA_VERSION=${VERSION} \
    PORT=8080 \
    TLS_PORT=8443 \
    DATA_DIR=/data \
    MUSIC_DIR=/music \
    MUSIC_DISPLAY_ROOT=/music \
    COVER_SIZE=640 \
    TRANSCODE_CACHE_MB=2048 \
    HOT_CACHE_MB=2048 \
    SESSION_TTL_DAYS=30 \
    COOKIE_SECURE=auto \
    TRUST_PROXY=false \
    ARGON_MEMORY_MIB=64 \
    ARGON_TIME=3 \
    ARGON_THREADS=4 \
    GOMEMLIMIT=128MiB \
    TZ=Asia/Shanghai

EXPOSE 8080 8443
VOLUME ["/data"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/api/health || exit 1

ENTRYPOINT ["/sbin/tini", "--", "/usr/local/bin/entrypoint.sh"]
