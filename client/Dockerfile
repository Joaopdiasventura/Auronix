FROM node:22-alpine AS build

WORKDIR /app

RUN corepack enable && corepack prepare yarn@1.22.22 --activate

COPY package.json yarn.lock ./
RUN yarn install --frozen-lockfile

COPY . .

ARG API_URL=/api
RUN yarn build --define "API_URL='${API_URL}'"

FROM nginx:1.31.11-alpine

ENV NGINX_ENVSUBST_FILTER=API_UPSTREAM
ENV API_UPSTREAM=server:8080
COPY nginx.conf /etc/nginx/templates/default.conf.template
COPY --from=build /app/dist/auronix/browser/ /usr/share/nginx/html/

EXPOSE 80
