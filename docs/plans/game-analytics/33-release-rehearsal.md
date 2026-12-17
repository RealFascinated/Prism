# 33 · Rehearse the one-way release with retained projects

## Purpose

Rehearse the one-way release with retained projects.

## Prerequisites

Merge [07](07-trait-snapshots.md), [32](32-performance-report.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

A production deployment, publishing, reset, old-wire support or proceeding with a missed performance target.

## Context

Existing Postgres V11, ClickHouse V55 and dashboard schema 20 advance to Postgres V16 (the 07e rules rewrite at V12, the table rename at V13 and the ENUM format rewrite at V14 included), and to ClickHouse V58 (V59 stays unused) for this release. SDK 0.3.0 requires explicit pairs. Existing stored IDs remain generic. Plugin artifacts are separate.

## Tasks

1. Add a rehearsal section to docs/deploy.md and an isolated upgrade suite T/analytics/actor/service/GameAnalyticsUpgradeTests.java. Use disposable copies of representative old data, dashboard revisions, internal projects and empty projects. Verify backup readability and checked-in OpenAPI before rehearsal.

2. Quiesce internal and external producers, block writes, drain pending and async buffers and run one migrator. Compare retained actor_day keys and extrema with raw events. Bootstrap touch bindings and retained first-touch states, reconcile actor snapshots, advance coverage and validate all project types, including internal generic. Test restart after an interrupted backfill.

3. Verify dashboard rows and revisions upgraded, old request versions rejected, seeded actor queries, health, admin notices and MCP previews. Switch producers and snippets together only after passing gates. Confirm correct platform jars, forwarding, unique server IDs and no mixed wire. Reopen test writes and observe late events, deletion and expiry.

4. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Require full builds, smoke tests, no missing typed inputs, no cross-project reads, exact cohort parity, readable archived history and successful repeated startup. Keep failures fenced for owner review.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-33-mcp.log" 2>&1)
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-33-client.log" 2>&1)
(cd clients/typescript && bun test && bun run typecheck && bun run build)
(cd clients/minecraft && flock "$TMPDIR/gradle.lock" ./gradlew clean build > "$TMPDIR/gradle-33-plugin.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'actor_first_touch|actor_sessions' backend/src/main/resources/db/migration
bash clients/minecraft/scripts/smoke.sh
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-33-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-33-build.log"
```

## Hand-off

This is the first release boundary. Subsequent files describe independent later enhancements on this baseline.
