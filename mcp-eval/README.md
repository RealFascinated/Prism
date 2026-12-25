# MCP eval

Gives a Claude model a set of dashboard-building requests (active sessions over time, top 5 events table, share pie, p95 latency stat with thresholds, and so on) and lets it work through the Prism MCP tools. Afterwards it reads each saved dashboard back, validates it with the server, and reports:

- the rate of valid dashboards
- tool calls per dashboard

It is not part of CI. Run it against a stack with real events after changing the guide, tool descriptions or server instructions. It saves dashboards, so use a dev project.

## Run

```sh
cd mcp-eval
bun install
export ANTHROPIC_API_KEY=...
bun eval.ts --url http://localhost:8080 --token prm_... [--project <project id>]
```

Create the token under Account > Access tokens with the `dashboards:write` scope. The key and token are never stored; pass the token with `--token` or the `PRISM_TOKEN` variable.

| Option | Meaning |
| --- | --- |
| `--url` | Prism base URL; the MCP endpoint is `<url>/api/mcp` |
| `--token` | access token (or `PRISM_TOKEN`) |
| `--project` | project id to build in; without it the model picks through `list_projects` |
| `--model` | Claude model, default `claude-sonnet-5-5` |
| `--max-turns` | model turns per prompt, default 30 |
| `--only` | run just prompt number n |

Each dashboard is named `eval-<timestamp>-<n>`; delete them in the app afterwards. The prompts live in `prompts.ts`.

## Type check

```sh
bunx tsc --noEmit
```
