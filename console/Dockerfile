FROM --platform=linux/amd64 node:22.12.0-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

# Unprivileged nginx (non-root, listens on 8080). nginx >= 1.27.3 re-resolves upstream names
# ("resolve"), so a recreated API container with a new IP is found again during rolling upgrades.
FROM --platform=linux/amd64 nginxinc/nginx-unprivileged:1.28.0-alpine
COPY --from=build /src/dist /usr/share/nginx/html
COPY nginx.conf /etc/nginx/nginx.conf
EXPOSE 8080
HEALTHCHECK --interval=5s --timeout=3s --retries=3 CMD wget -qO- http://127.0.0.1:8080/lb-health >/dev/null || exit 1
