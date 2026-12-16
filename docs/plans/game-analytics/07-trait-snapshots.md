# 07 · Read retained actor profiles as of an instant

## Purpose

Read retained actor profiles as of an instant.

## Prerequisites

Merge [06c](06c-typed-dashboard-schema.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Postgres actor records, patch merging, alias lookup, timeline UI and individual erasure.

## Context

prism.actor_traits carries the entire snapshot, partition context and stable UUIDv7 trait_revision in events.properties. Timestamp is the corrected event instant. A mutable player name is never a key.

## Tasks

1. Create Q/compiler/ActorProfileCompiler.java for a bounded typed lookup of nonempty ID in events. Bind authenticated project, enabled kind, exact ID, timestamp through min(at,now) and current retained floor. Select the entire snapshot with argMax ordered by timestamp, revision and deterministic payload tie break. Remove revision and partition metadata. Never combine keys from older snapshots.

2. Create A/actor/{controller/ActorProfileController,service/ActorProfileService,dto/ActorProfileResponse}.java. Serve VIEW GET /api/v1/projects/{projectId}/actors/profile?kind=…&id=…&at=… using query settings and bound parameters. Default at to now. Return observed_at and traits or a stable actor_profile_not_found error for no retained snapshot. Validate input and mark PUBLIC content untrusted.

3. Add F/lib/queries/actor-profile.ts with project, kind, ID and as-of in the query key. Update R/mcp/guide/instrumenting.md with replace semantics. Create T/analytics/actor/controller/ActorProfileEndpointTests.java.

4. Apply the API workflow (rules: API changes).

5. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Check old/new snapshots, removed fields, ties, expired and future events, two servers, project and kind isolation and forbidden VIEW. Verify browser text is data only.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-07-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-07-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'actor_profile_not_found|argMax' backend/src/main/java/cc/fascinated/prism/analytics
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-07-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-07-build.log"
```

## Hand-off

ActorProfileResponse exposes observed_at and traits. The source remains ClickHouse. Manual notes use a separate API.
