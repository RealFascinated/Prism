# Prism

A personal, self-hosted analytics app. Clients send events to Prism, which stores them in ClickHouse; accounts, orgs, projects and dashboards live in Postgres.

## Layout

- `backend/`: Spring Boot app (Gradle, Java 25)
- `frontend/`: TanStack Start SSR app (bun)
- `clients/`: generated TypeScript client and the ingest-only Java client
- `docker/`: Dockerfiles and `compose.dev.yml`
- `benchmarks/`: load and data generator, benchmark suite
- `mcp-eval/`: eval script for the MCP server (not part of CI)
- `plans/`: design docs

## Local development

```sh
docker compose -f docker/compose.dev.yml up -d
cd backend && ./gradlew bootRun
```

See [docs/dev.md](docs/dev.md) for the one-click IntelliJ setup, ports and schema changes.

Connect an AI assistant to Prism with the [MCP server](docs/mcp.md).

Move old events to S3 with [tiered ClickHouse storage](docs/clickhouse-storage.md).

Design docs start at [plans/overview.md](plans/overview.md).
