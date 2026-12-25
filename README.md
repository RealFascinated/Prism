# Prism

A personal, self-hosted analytics app. Clients send events to Prism, which stores them in ClickHouse; accounts, orgs, projects and dashboards live in Postgres.

## Layout

- `backend/`: Spring Boot app (Gradle, Java 25)
- `frontend/`: TanStack Start SSR app (bun)
- `clients/`: the TypeScript and ingest-only Java clients, with shared test vectors
- `docker/`: `compose.dev.yml`, bench and seed compose files, and ClickHouse config (the Dockerfiles live in `backend/` and `frontend/`)
- `benchmarks/`: load and data generator, benchmark suite
- `mcp-eval/`: eval script for the MCP server (not part of CI)
- `docs/plans/`: design docs

## Local development

```sh
docker compose -f docker/compose.dev.yml up -d
cd backend && ./gradlew bootRun
```

See [docs/dev.md](docs/dev.md) for the one-click IntelliJ setup, ports and schema changes.

Connect an AI assistant to Prism with the [MCP server](docs/mcp.md).

Move old events to S3 with [tiered ClickHouse storage](docs/clickhouse-storage.md).

Design docs start at [docs/plans/game-analytics](docs/plans/game-analytics/00-index.md).
