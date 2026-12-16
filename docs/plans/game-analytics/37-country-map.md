# 37 · Render a country map within Players

## Purpose

Render a country map within Players. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) and [36](36-connection-details.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`.

## Out of scope

A dashboard map type, location precision below country, external geocoding calls and storing continent.

## Context

The Players sidebar and F/routes/_app/$orgSlug/$projectSlug/players.tsx already expose accessible country and continent breakdowns. Continent is computed by B/common/geo/Continents.java.

## Tasks

1. Create F/components/games/minecraft/player-country-map.tsx and F/lib/country-map.ts. Bundle a reviewed licensed generalized country boundary asset in F/lib/countries.geo.json and provenance in new docs/map-attribution.md. Map ISO alpha-2 results only. Use F/lib/echarts.ts for a page-local view with keyboard-accessible table and legend.

2. Reuse F/lib/queries/players.ts actors acquisition_dimension country new_actors over the selected range. Keep Unknown outside geometry, show truncated and missing countries distinctly from observed zero, and do not send queries to a map service. Show no provider credit on the map.

3. Add the view in F/components/games/minecraft/player-geography.tsx and F/lib/country-map.test.ts covering loading, empty, coverage pending, unknown, territories, accessible table parity, mobile size and project navigation.

## Acceptance checks

Verify accessible totals match the exact same structured response and loading the page makes no third-party map calls.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'player-country-map|countries.geo.json' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-37-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-37-build.log"
```

## Hand-off

Players owns map rendering. Shared dashboard schema remains unchanged.
