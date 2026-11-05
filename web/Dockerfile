# 1) build the React app
FROM node:22-alpine AS client
WORKDIR /client
COPY client/package.json client/package-lock.json ./
RUN npm ci
COPY client/ ./
RUN npm run build

# 2) the Express gateway, serving the built app
FROM node:22-alpine
ENV NODE_ENV=production
WORKDIR /app/server
COPY server/package.json server/package-lock.json ./
RUN npm ci --omit=dev
COPY server/src ./src
COPY --from=client /client/dist /app/client/dist
ENV CLIENT_DIST=/app/client/dist
USER node
EXPOSE 3000
CMD ["node", "src/index.js"]
