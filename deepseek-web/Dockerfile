# ---- Stage 1: Build Vue 3 Production Bundle ----
ARG NODE_BASE_IMAGE=crpi-6982dtmmaybt2sft.cn-shanghai.personal.cr.aliyuncs.com/renh/node:22-alpine
ARG NGINX_BASE_IMAGE=crpi-6982dtmmaybt2sft.cn-shanghai.personal.cr.aliyuncs.com/renh/nginx:1.27-alpine

FROM ${NODE_BASE_IMAGE} AS builder
WORKDIR /build

ARG NPM_REGISTRY=https://registry.npmmirror.com

COPY package.json package-lock.json ./
RUN npm ci --registry=${NPM_REGISTRY}

COPY . ./
RUN npm run build

# ---- Stage 2: Serve Static Assets & Reverse Proxy ----
FROM ${NGINX_BASE_IMAGE}

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /build/dist /usr/share/nginx/html

EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
