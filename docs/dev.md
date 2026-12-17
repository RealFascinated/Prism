# Local development

## Prerequisites

- Docker with the compose plugin
- JDK 25
- [bun](https://bun.sh)

## One click (IntelliJ IDEA)

Open the repo root in IDEA and let it import the Gradle project in `backend/`. Shared run configurations are in `.idea/runConfigurations/`:

| Configuration | What it does |
| --- | --- |
| `Prism: Run All` | Starts Backend and Frontend (Backend brings up the dev stack itself) |
| `Dev Stack` | `docker compose up -d --wait`: returns once Postgres, ClickHouse, Dragonfly, Mailpit and the S3 server are healthy, with the `prism-dev` bucket created |
| `Backend` | Gradle `bootRun`: starts the dev stack, then the app with the `dev` profile |
| `Frontend` | `bun install` then the Vite dev server |
| `Backend: Build`, `Backend Tests`, `Backend: Export OpenAPI` | Gradle `build`, `test`, `exportOpenApi` |
| `Frontend: Build`, `Regenerate API clients` | `bun run build`, `bun run generate:api` |

## Terminal equivalents

```sh
cd backend && ./gradlew bootRun
cd frontend && bun install && bun run dev
```

`bun run dev` proxies `/api` to `http://localhost:8080` and uses the same address for server-side rendering. The production frontend (`bun server.ts`, the Docker image) requires `PRISM_API_URL`, the backend base URL reachable from the frontend container (for example `http://backend:8080`); it has no default and the server refuses to start without it. Pages are rendered on the server with the visitor's session cookie forwarded to that address.

`bootRun` activates the `dev` profile (`application-dev.yml`), whose values match the compose stack. `application.yml` has no defaults for connections or secrets, so any other launch (for example `java -jar`) must supply every variable below or startup fails naming the missing one.

## Production environment variables

Set these in Coolify (all required, no defaults):

| Variable | Purpose |
| --- | --- |
| `POSTGRES_URL`, `POSTGRES_USER`, `POSTGRES_PASSWORD` | Postgres (JDBC URL) |
| `CLICKHOUSE_URL`, `CLICKHOUSE_USER`, `CLICKHOUSE_PASSWORD`, `CLICKHOUSE_DATABASE` | ClickHouse HTTP |
| `DRAGONFLY_HOST`, `DRAGONFLY_PORT`, `DRAGONFLY_PASSWORD` | Dragonfly |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASSWORD`, `SMTP_FROM` | SMTP |
| `TOTP_ENCRYPTION_KEY`, `TOTP_ENCRYPTION_KEY_ID` | TOTP secret encryption |
| `MAIL_ENCRYPTION_KEY` | Queued email encryption |
| `S3_ENDPOINT`, `S3_REGION`, `S3_BUCKET`, `S3_ACCESS_KEY`, `S3_SECRET_KEY` | S3-compatible object storage for project icons; the bucket must already exist |
| `PUBLIC_BASE_URL` | Public URL, the base of every emailed link |

Optional: `CLIENT_IP_HEADER` (default `CF-Connecting-IP`), `S3_PATH_STYLE` (default `false`; set `true` for most self-hosted S3 servers).

## Ports

| Service | URL |
| --- | --- |
| Frontend | http://localhost:3000 (proxies `/api` to the backend) |
| Backend | http://localhost:8080 (health: `/actuator/health`) |
| Mailpit UI | http://localhost:8025 (SMTP on 1025): every email the app sends lands here, including verification and password reset links |
| ClickHouse HTTP | http://localhost:8123 (native 9000) |
| Postgres | localhost:5432, database/user/password `prism` |
| Dragonfly | localhost:6379, password `prism` |
| S3 (RustFS) | http://localhost:9100, bucket `prism-dev`, access key `prism-dev`, secret `prism-dev-secret`, path-style |

## Schema changes

Dev data is kept. Every schema change is a new numbered migration file (Flyway for Postgres, the in-house migrator for ClickHouse); never edit an existing migration and never run `down -v`.

## Example data

`clients/minecraft/examples/minecraft-server/` simulates Minecraft server telemetry (with optional backfill) and ships a matching dashboard; see its README.

## Design tokens (frontend)

- Radii come from `--radius` in `frontend/src/styles.css`; Tailwind maps `rounded-sm/md/lg` to the derived steps. No other radius classes or px values.
- `rounded-sm` (2px): items inside menus, kbd, small marks. `rounded-md` (4px): every control (buttons, inputs, selects, badges, tabs, menu items, tiles).
- `rounded-lg` (6px): surfaces (cards, dashboard panels, popovers, dialogs, sheets, menus, empty states, toasts). `rounded-full`: avatars and dots only.
- Controls are `h-8` everywhere (`h-7` for `size="sm"` buttons); joined groups use `ButtonGroup`/`InputGroup`, which square the inner corners.
- Add UI pieces with `bunx shadcn@latest add <name>`; check the diff before overwriting an existing file.

## Seeded instance

For UI work against realistic data (two orgs, six projects, a week of events and metrics, a dashboard with every panel type, members, invites and access tokens), run a separate instance on its own Postgres and ClickHouse (`docker/compose.seed.yml`, ports 5433 and 8124) so the regular dev stack is never touched:

```sh
docker compose -f docker/compose.seed.yml up -d --wait
scripts/run-seed-backend.sh                                   # backend on :8081
cd frontend && PRISM_API_URL=http://localhost:8081 bun run dev --port 3001   # frontend on :3001
scripts/seed-dev.sh                                           # once, on a fresh database
```

The script prints the logins (`dev@prism.test` / `prism-dev-password`) into `seed-credentials.txt`. Reset with `docker compose -f docker/compose.seed.yml down -v` (this project only).
