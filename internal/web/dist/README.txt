This folder receives the built React frontend (web/dist) before the Go binary is compiled.

Docker builds it automatically (see Dockerfile). For a local build:

  cd web && npm ci && npm run build
  rm -rf ../internal/web/dist && cp -r dist ../internal/web/dist
  cd .. && go build -o vega ./cmd/vega

Only this placeholder file is kept in git; the real bundle is generated at build time.
