# syntax=docker/dockerfile:1
# Admin web (Task 21): static build served by nginx. Build: docker compose build admin-web

# ---------------------------------------------------------------- stage 1: build (Node 22)
# Debian (glibc), like the machine that wrote package-lock.json: Vite/rolldown's native binary for
# that platform is in the lockfile. Nothing of this stage (node, node_modules, sources) ships.
FROM node:22.23.4-bookworm-slim AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY index.html vite.config.ts tsconfig.json tsconfig.app.json tsconfig.node.json ./
COPY public ./public
COPY src ./src
# The API URL as the admin's BROWSER reaches it. VITE_* values are public and baked into the bundle:
# never a secret here.
ARG VITE_API_URL=http://localhost:8080
RUN VITE_API_URL="$VITE_API_URL" npm run build

# ---------------------------------------------------------------- stage 2: nginx, non-root
# nginx-unprivileged: official nginx build that runs as uid 101 and listens on 8080 (no root, no port < 1024).
FROM nginxinc/nginx-unprivileged:1.30.6-alpine
ARG VITE_API_URL=http://localhost:8080
# Used by the CSP template below (connect-src): the bundle may only call this API origin.
ENV API_ORIGIN=$VITE_API_URL
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=3s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/healthz > /dev/null || exit 1
