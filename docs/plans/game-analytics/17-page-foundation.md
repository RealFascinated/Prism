# 17 · Build typed query helpers and pack-driven page navigation

## Purpose

Build typed query helpers, pack-driven page navigation and the shared page controls every curated page uses.

## Prerequisites

Merge [03](03-project-types.md), [15](15-actor-query-api.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

Dashboard definitions, dashboard rendering, per-page endpoints, storing page results and page-specific time controls.

## Context

F/lib/queries/analytics.ts panelQuery handles dashboard-specific transformations. Dedicated pages must issue structured QueryRequest values directly. F/lib/queries/packs.ts resolves projectPackQuery(projectId).

## Tasks

1. Create F/lib/queries/game-analytics.ts using generated QueryRequest and QueryResponse in F/api/schema.d.ts, F/lib/api.ts and F/lib/api-request.ts requireData. Use POST /api/v1/projects/{projectId}/query from F/lib/queries/analytics.ts. Bind path projectId from the route. Key requests by project, range, filters, stream, kind, horizon and measure. Pass cancellation signals on navigation.

2. Create F/lib/pack-pages.ts: a generic registry that maps a page ID from the project's pack to its component, plus the route guard. The file lists no page IDs. Game folders register their components (Minecraft from F/components/games/minecraft/index.ts), and a page is reachable only when the pack lists its ID. Extend F/components/app-sidebar.tsx and F/routes/_app/$orgSlug/$projectSlug/route.tsx to use the stored pack and preserve all ordinary links. Unsupported deep links use project-not-found. Load VIEW data and expose activation by EDIT_SETTINGS only.

3. Create F/components/game-query-state.tsx for per-section loading, retry, empty, disabled preset, missing observation, immature return, partial, lag and truncation. Never convert unknown to zero. Show a stale warning only when the newest data is older than the stale threshold; never show "updated" or "ago" text. Show metrics the installed plugins cannot provide (for example TPS without the Paper plugin) as unavailable with the plugin that provides them, never as zero. Keep accessible tabular equivalents for charts.

4. Create F/lib/queries/game-page.ts with gamePageSearchSchema = timeRangeSearchSchema.extend({refresh, server, compare}) and F/components/game-page-toolbar.tsx that renders PageToolbar with TimeRangePicker and RefreshControl exactly as F/components/static-dashboard-viewer.tsx does (same placement, refreshChoicesFor and refreshIntervalMs from F/lib/dashboards.ts, URL updates through onSearchChange). Every curated route uses validateSearch: gamePageSearchSchema. No per-card range controls and no subtitles: PageHeader gets a title only.

5. Create F/components/{summary-table,filter-chips,row-drawer,compare-toggle}.tsx. The summary table sits beside a page's main chart and shows now, peak, low, median and change against the previous period from the same series. The Compare toggle sets compare and overlays the previous period on time charts with a second request over the shifted range. Filter chips above tables show each value with its count and narrow the table. Row click opens the drawer with that row's details; a server row's action sets server in the URL to scope the page. Unattributed and Unknown render as ordinary rows.

6. Add F/lib/{pack-pages,queries/game-analytics}.test.ts covering URL scoping, public route denial, project switching, cancellation, absent preset and null ratios, plus F/lib/queries/game-page.test.ts for search round-trips of range, refresh, server and compare.

## Acceptance checks

Check generic project navigation is unchanged, direct links require the declared page, old project data is never displayed during transition and failed sections retry independently.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'gameAnalyticsQuery|guardPackPage' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-17-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-17-build.log"
```

## Hand-off

gameAnalyticsQuery(projectId,request), guardPackPage(projectId,pageId), gamePageSearchSchema, GamePageToolbar and the controls in F/components/{summary-table,filter-chips,row-drawer,compare-toggle}.tsx are shared by every curated page.
