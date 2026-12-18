# syntax=docker/dockerfile:1.7
# Builds the web portal and serves it with an unprivileged NGINX (SPA routing + API reverse proxy).
FROM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
COPY packages ./packages
COPY apps/web-portal/package.json apps/web-portal/package.json
RUN npm ci --no-audit --no-fund
COPY tooling ./tooling
COPY apps/web-portal ./apps/web-portal
RUN npm run build -w @ecm/web-portal

FROM nginxinc/nginx-unprivileged:1.27-alpine
COPY nginx.conf /etc/nginx/templates/default.conf.template
ENV BACKEND_HOST=backend
COPY --from=build /src/apps/web-portal/dist /usr/share/nginx/html
EXPOSE 8080
