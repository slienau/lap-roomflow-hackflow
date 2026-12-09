# syntax=docker/dockerfile:1

# --- Build stage: Node, produces static files in dist/ ------------------------
FROM node:26.14.0-alpine AS build
WORKDIR /app
# Dependencies first: this layer stays cached until package*.json changes.
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

# --- Runtime stage: Nginx serves the SPA and proxies /api/ to the gateway -----
FROM nginx:1.30.8-alpine
COPY --from=build /app/dist /usr/share/nginx/html
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
ENV GATEWAY_URL=http://gateway:8080
# Served to the SPA as /config.json; compose overrides them from .env.
ENV CAMPUS_TIMEZONE=Europe/Berlin
ENV DASHBOARD_REFRESH_INTERVAL=PT5S
# Readings older than 3 × SIMULATOR_INTERVAL show "No Signal" in Live Occupancy.
ENV SIMULATOR_INTERVAL=PT5S
# Live updates (docs/services/live-updates.md#configuration): only "true" opens the stream.
ENV LIVE_UPDATES_ENABLED=true
ENV DASHBOARD_LIVE_REFRESH_INTERVAL=PT30S
EXPOSE 80
# busybox wget ships with the Alpine base image.
HEALTHCHECK --interval=10s --timeout=5s --start-period=10s --retries=5 \
  CMD wget -qO- http://127.0.0.1/ > /dev/null || exit 1
