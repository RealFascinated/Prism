# 07 · Store and read the latest actor traits

## Purpose

Store the latest trait snapshot of each actor in Postgres and read it with the actor's session activity.

## Prerequisites

Merge [06c](06c-typed-dashboard-schema.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Postgres actor records, patch merging, alias lookup, timeline UI and individual erasure. The `actor_traits` table is a latest-only snapshot per actor, not an actor record: it holds no history and no patches.

## Context

The client sends prism.actor_traits as an ordinary event. Its properties carry the entire snapshot, partition context and stable UUIDv7 trait_revision. Ingest does not write these events to ClickHouse: it upserts one row per (project, actor kind, actor id) into Postgres `actor_traits`. The newest snapshot by timestamp, then by revision, wins, so an older or retried batch never replaces a newer one. Partition context and trait_revision are bookkeeping and are not stored in the traits. A mutable player name is never a key.

## Tasks

1. Add the Flyway `actor_traits` table, its entity and repository, and the ingest upsert (last write wins by timestamp then revision). Remove the ClickHouse profile compiler.

2. Create A/actor/{controller/ActorProfileController,service/ActorProfileService,dto/ActorProfileResponse}.java. Serve VIEW GET /api/v1/projects/{projectId}/actors/profile?kind=…&id=… using the project from the session and bound parameters. Return observed_at and traits or a stable actor_profile_not_found error for no stored snapshot. Validate input and mark PUBLIC content untrusted.

3. Add F/lib/queries/actor-profile.ts with project, kind and ID in the query key. Update R/mcp/guide/instrumenting.md with replace semantics. Create T/analytics/actor/controller/ActorProfileEndpointTests.java.

4. Apply the API workflow (rules: API changes).

5. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Check old/new snapshots, removed fields, older and retried batches arriving after newer ones, two servers, project and kind isolation and forbidden VIEW. Verify browser text is data only.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-07-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-07-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'actor_profile_not_found|actor_traits' backend/src/main/java/cc/fascinated/prism/analytics
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-07-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-07-build.log"
```

## Hand-off

ActorProfileResponse exposes observed_at and traits. The source is Postgres `actor_traits`. Manual notes use a separate API.
