# syntax=docker/dockerfile:1

# Выбирает базовый Docker-образ и начинает стадию сборки или запуска.
FROM node:22-bookworm-slim AS build

WORKDIR /app
COPY package.json package-lock.json ./
# Выполняет команду во время сборки образа.
RUN npm ci
COPY public/ public/
COPY src/ src/
# Выполняет команду во время сборки образа.
RUN npm run build

# Выбирает базовый Docker-образ и начинает стадию сборки или запуска.
FROM nginx:stable-alpine

ENV API_UPSTREAM=http://backend:8080
ENV NGINX_ENVSUBST_FILTER=^API_UPSTREAM$

COPY --from=build /app/build/ /usr/share/nginx/html/
# Копирует исходные файлы или результат предыдущей стадии в образ.
COPY <<'NGINX' /etc/nginx/templates/default.conf.template
# описывает HTTP-сервер Nginx, который обслуживает собранный интерфейс.
server {
    listen 80;
    root /usr/share/nginx/html;
    index index.html;
    client_max_body_size 10m;

    # определяет обработку запросов, соответствующих указанному пути.
    location ^~ /api/ {
        resolver 127.0.0.11 valid=10s ipv6=off;
        set $api_upstream ${API_UPSTREAM};
        # удаляет префикс `/api` перед отправкой запроса серверу.
        rewrite ^/api(/.*)$ $1 break;
        # пересылает запрос на backend.
        proxy_pass $api_upstream;
        proxy_set_header Host $http_host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

    # определяет обработку запросов, соответствующих указанному пути.
    location /static/ {
        # проверяет наличие файла и для клиентских маршрутов возвращает `index.html`.
        try_files $uri =404;
    }

    # определяет обработку запросов, соответствующих указанному пути.
    location / {
        # проверяет наличие файла и для клиентских маршрутов возвращает `index.html`.
        try_files $uri $uri/ /index.html;
    }
}
NGINX

EXPOSE 80
