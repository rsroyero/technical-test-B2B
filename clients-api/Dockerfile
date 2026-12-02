# Build: compile TypeScript, then keep only production dependencies.
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY tsconfig.json tsconfig.build.json nest-cli.json ./
COPY src ./src
RUN npm run build && npm prune --omit=dev

# Runtime: compiled code and production dependencies only, run by an unprivileged user.
FROM node:22-alpine
# Node does not handle signals when it runs as process 1; tini forwards them so the container
# stops at once on `docker stop` instead of waiting to be killed.
RUN apk add --no-cache tini
ENV NODE_ENV=production
WORKDIR /app
COPY --from=build /app/package.json ./
COPY --from=build /app/node_modules ./node_modules
COPY --from=build /app/dist ./dist
USER node
EXPOSE 8082
ENTRYPOINT ["/sbin/tini", "--"]
CMD ["node", "dist/main.js"]
