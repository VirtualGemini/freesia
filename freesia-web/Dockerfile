# syntax=docker/dockerfile:1
FROM node:26.15.1-alpine AS build
WORKDIR /app
ENV HUSKY=0
RUN npm install --global pnpm@11.29.1
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
RUN --mount=type=cache,target=/pnpm/store pnpm install --frozen-lockfile --store-dir /pnpm/store
COPY .env .env.production index.html LICENSE tsconfig.json vite.config.ts ./
COPY tooling/ tooling/
COPY vendor/ vendor/
COPY public/ public/
COPY src/ src/
# 两种部署均使用正式静态构建，同源 API 不包含环境地址或任何后端凭据。
ENV VITE_API_URL="" VITE_BASE_URL="/"
# 与后端共用 BuildKit 排他锁；仅镜像构建限制并发，不改变本地开发及 CI。
RUN --mount=type=cache,id=freesia-build-slot,target=/run/freesia-build,sharing=locked \
    FREESIA_LOW_MEMORY_BUILD=1 GOMEMLIMIT=96MiB GOMAXPROCS=2 \
    node --optimize-for-size --max-old-space-size=1280 node_modules/vite/bin/vite.js build \
    && node_modules/.bin/vue-tsc --noEmit

FROM nginx:stable-alpine
COPY docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/ /usr/share/nginx/html/
EXPOSE 80
