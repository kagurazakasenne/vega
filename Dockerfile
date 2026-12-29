# ---------------------------------------------------------------------------
# Stage 1 — build the React frontend
# ---------------------------------------------------------------------------
FROM node:22-alpine AS frontend
WORKDIR /src/web

# NPM_REGISTRY can be pointed at a mirror when registry.npmjs.org is slow.
ARG NPM_REGISTRY=https://registry.npmjs.org
COPY web/package.json web/package-lock.json ./
RUN npm config set registry "${NPM_REGISTRY}" && npm ci --no-audit --no-fund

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
RUN go build -trimpath -ldflags="-s -w" -o /out/vega ./cmd/vega

# ---------------------------------------------------------------------------
# Stage 3 — minimal runtime (Alpine + FFmpeg)
# ---------------------------------------------------------------------------
FROM alpine:3.22

ARG VERSION=1.1.1

LABEL org.opencontainers.image.title="Vega" \
      org.opencontainers.image.description="Indigo folder-first movie, series and audiobook server for fnOS / NAS" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.license="MIT"

# ffmpeg/ffprobe: probing, thumbnails, subtitles, remux/transcode.
# pciutils: lspci names the detected GPUs (核显 / 独显) in the settings UI.
# tini: PID 1 that reaps zombie ffmpeg children. su-exec: drop root after chown.
RUN apk add --no-cache ffmpeg ca-certificates tzdata tini su-exec pciutils \
    && rm -rf /var/cache/apk/* /tmp/* \
    && addgroup -S -g 1000 vega \
    && adduser -S -D -H -u 1000 -G vega -h /nonexistent -s /sbin/nologin vega \
    && mkdir -p /data /media/movies /media/series /media/audiobooks \
    && chown vega:vega /data

COPY --from=backend /out/vega /usr/local/bin/vega
COPY docker/entrypoint.sh /usr/local/bin/entrypoint.sh
RUN chmod 0755 /usr/local/bin/entrypoint.sh

# Sensible defaults. Override in docker-compose / fnOS UI as needed.
ENV VEGA_VERSION=${VERSION} \
    PORT=8080 \
    TLS_PORT=8443 \
    DATA_DIR=/data \
    MOVIES_DIR=/media/movies \
    SERIES_DIR=/media/series \
    AUDIOBOOKS_DIR=/media/audiobooks \
    TRANSCODE_CACHE_MB=8192 \
    HOT_CACHE_MB=2048 \
    HWACCEL=auto \
    SESSION_TTL_DAYS=30 \
    COOKIE_SECURE=auto \
    TRUST_PROXY=false \
    ARGON_MEMORY_MIB=64 \
    ARGON_TIME=3 \
    ARGON_THREADS=4 \
    GOMEMLIMIT=192MiB \
    TZ=Asia/Shanghai

EXPOSE 8080 8443
VOLUME ["/data"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/api/health || exit 1

ENTRYPOINT ["/sbin/tini", "--", "/usr/local/bin/entrypoint.sh"]
