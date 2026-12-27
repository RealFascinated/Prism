# syntax=docker/dockerfile:1
FROM oven/bun:1.5.0 AS production-dependencies
WORKDIR /app
COPY package.json bun.lock ./
RUN bun install --frozen-lockfile --production

FROM oven/bun:1.5.0 AS build
WORKDIR /app
COPY package.json bun.lock ./
RUN bun install --frozen-lockfile
COPY . .
RUN bun run build

FROM oven/bun:1.5.0-slim
WORKDIR /app
# PRISM_API_URL (backend base URL) is required at runtime and has no default.
ENV NODE_ENV=production
COPY --from=build --chown=bun:bun /app/dist ./dist
COPY --from=production-dependencies --chown=bun:bun /app/node_modules ./node_modules
COPY --from=build --chown=bun:bun /app/package.json ./
COPY --from=build --chown=bun:bun /app/server.ts ./
COPY --from=build --chown=bun:bun /app/src/server ./src/server
USER bun
EXPOSE 3000
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
	CMD ["bun", "-e", "const response = await fetch(`http://127.0.0.1:${process.env.PORT ?? 3000}/healthz`); process.exit(response.ok ? 0 : 1)"]
CMD ["bun", "server.ts"]
