# Minecraft server example

Simulates the telemetry of one or more Minecraft servers and sends it to Prism with `prism-analytics-client`: `tps`, `mspt`, `player_count`, `loaded_chunks`, `memory_used_mb` and `entities` every tick, plus `player_join`, `player_quit`, `chat_message`, `player_death` and `command_run` events, and `first-action` events for new players (whose `player_quit` has `lifetime_sessions` 1), which feed the "First things new players do" table. `dashboard.json` is a matching dashboard.

## Run the simulator

Build the client once (`cd ../../clients/typescript && bun install && bun run build`), then:

```sh
bun install
PRISM_URL=http://localhost:8080 PRISM_API_KEY=... bun run start
```

Use a secret API key from the project's settings. Stop with Ctrl+C.

| Variable | Required | Meaning |
| --- | --- | --- |
| `PRISM_URL` | yes | Address of Prism without a path, for example `https://prism.example.com` |
| `PRISM_API_KEY` | yes | Secret API key of the project |
| `SERVER_NAMES` | no | Comma-separated server names, default `survival,creative` |
| `INTERVAL_SECONDS` | no | Seconds between ticks, default `10` |
| `BACKFILL_HOURS` | no | Hours of history to send first, 0 to 168, default `0` |

## Create the dashboard

Create it from the project's dashboards page, or with a script that signs in and posts `dashboard.json`:

```sh
PRISM_URL=http://localhost:8080 PRISM_EMAIL=you@example.com PRISM_PASSWORD=... \
PRISM_PROJECT_ID=<project id> bun run create-dashboard
```

The equivalent API call is `POST /api/v1/projects/{projectId}/dashboards` with the file as the body, from a signed-in session.
