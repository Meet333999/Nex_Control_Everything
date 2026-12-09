FROM node:22-alpine AS builder
WORKDIR /app
RUN apk add --no-cache python3 make g++
COPY package*.json ./
RUN npm ci
COPY tsconfig.json ./
COPY src ./src
RUN npm run build

FROM node:22-alpine
WORKDIR /app
ENV NODE_ENV=production
COPY package*.json ./
RUN apk add --no-cache python3 make g++ && npm ci --omit=dev && apk del python3 make g++
COPY --from=builder /app/dist ./dist
RUN mkdir -p /data
ENV DB_PATH=/data/nexus-signaling.db
EXPOSE 8443
USER node
CMD ["node", "dist/index.js"]
