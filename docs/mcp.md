# Prism MCP server

Connect an AI assistant (Claude Code, Claude Desktop, or any MCP client) to Prism so it can read and build dashboards for you.

## Create a token

1. Open **Account > Access tokens**.
2. Create a token: give it a name, pick its scopes, optionally restrict it to some projects and set an expiry.
3. Copy the token (it starts with `prm_`). It is shown once.

## Connect

```sh
claude mcp add --transport http prism https://<host>/api/mcp --header "Authorization: Bearer prm_..."
```

Any other client needs the URL `https://<host>/api/mcp` (streamable HTTP) and the header `Authorization: Bearer prm_...`.

## Scopes

| Scope | Allows |
| --- | --- |
| `dashboards:read` | List projects, events, properties and metrics, read dashboards and their history, preview panels, validate definitions, read the guide |
| `dashboards:write` | Everything in `dashboards:read`, plus create, edit, duplicate and restore dashboards |

A client only sees the tools its token can use.

## What it can do

- Find your projects, event names, properties and their values, and your metrics (counters, gauges, histograms) with their labels, series and cardinality.
- Read dashboards and their revisions.
- Preview a panel to check that it returns data before saving it.
- Create dashboards, add, change, move and remove panels and rows, change the time range, refresh and variables, rename, duplicate, and restore an earlier revision.
- Try any change first with `dryRun`, which shows what would be saved without saving it.

Deleting a whole dashboard is not possible through MCP. Do it in the app.

Display formats label a value and never convert between per second and per minute: a rate uses the query's `per`, and a counter rate is units per time, so the format must match (`per: "1m"` with `events_per_minute`, a bytes counter with `per: "1s"` and `bytes_per_second`). The guide describes how each rate, CPU and per-item format reads and shows its value.

The assistant also gets a guide to dashboards (tool `get_dashboard_guide`, resources `prism://guide/<topic>`), the dashboard schema (`prism://schema/dashboard`), and three prompts: `build_dashboard`, `review_dashboard` and `instrument_service` (add metrics to a service with the Java or TypeScript client). Metric tools: `list_metrics`, `list_metric_labels`, `list_label_values`, `list_metric_series` and `get_metric_cardinality`; `preview_panel` and the dashboard tools accept panels with `source: "metrics"`, and the guide topics `metrics` and `instrumenting` explain them. Actor tools: `list_actor_kinds`, which lists the project's pack, the metric names each actor family accepts and the enabled actor kinds with their streams, partition key and acquisition dimensions, the names an `actors` query must use; `list_servers`, which lists the active servers of a Minecraft project with their exact ids (deleted servers are not listed), for a filter on the `server` label or a variable; the guide topic `actors` explains actor queries, their metric families, `horizon_days`, coverage and the building state. A time-series panel can chart several aggregations of one source in one chart (for example p50, p95 and p99) with `metrics` and `interval`; each series is named by its metric key, and with `group_by` by the group and the key. A histogram metric can also be drawn as a heatmap panel (`type: "heatmap"`, query `value_buckets`): time on one axis, the value range of the observations on the other, and the colour showing how many fell in each cell; `preview_panel` reports its interval, non-empty cell count and lowest and highest value edge.

## Project restriction

A token can be limited to chosen projects. It cannot see or change any other project, even ones you belong to.

## Permissions

A token acts with your permissions. It can never do more than you can: you need the Editor or Admin role in a project to change its dashboards, and archived projects cannot be changed. The scopes and project restriction can only narrow what it may do.

## Revoke a token

Open **Account > Access tokens** and revoke it. It stops working at once. Revoke a token if it leaks, and give each client its own token. Changes made through a token appear in the dashboard's revision history, so you can restore an earlier version.
