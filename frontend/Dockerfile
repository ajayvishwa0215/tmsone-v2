FROM node:26-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY index.html tsconfig.json vite.config.ts ./
COPY public ./public
COPY src ./src
RUN npm run build

FROM nginx:stable-alpine
COPY --from=build /app/dist/ /usr/share/nginx/html/
COPY gateway.conf.template /etc/nginx/templates/default.conf.template
ENV NGINX_ENVSUBST_FILTER="^(API_PORT|FRONTEND_PORT|NGINX_LOG_LEVEL)$" API_PORT=8080 FRONTEND_PORT=8443 NGINX_LOG_LEVEL=warn
EXPOSE 8443
