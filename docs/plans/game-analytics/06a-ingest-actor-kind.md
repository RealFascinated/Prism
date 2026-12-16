# 06a · Ingest events with actor kinds

## Purpose

Accept explicit `(actor_kind, actor_id)` pairs on ingest and validate their context and traits. Ingest stores the kind; no query reads it yet (06b, 06c).

## Prerequisites

Merge [04](04-actor-kinds.md), [05](05-event-storage.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Query compilation, dashboard schema, client releases (06c), alias inference, implicit generic IDs on new input, per-actor Postgres writes and a second event transport.

## Context

events has actor_kind default generic and actor_id default empty (05). I/dto/IngestRequest.java documents the wire. I/service/IngestService.java parses JSON after authentication. I/validation/EventValidator.java rejects per index. A/actor/service/ActorKindService.resolve(projectId,kinds) supplies published rules. This wire change is breaking; no release ships between 06a and 06c, so no old-wire acceptance is kept.

## Tasks

1. Add actor_kind to IngestRequest.IngestEvent, I/validation/ValidatedEvent.java and I/clickhouse/EventWriter.java JSONEachRow. Update B/platform/monitoring/SlowQueryRecorder.java and internal writers explicitly. A pair is both absent or both valid. Reject explicit null, blanks, malformed kinds, IDs over 1024 characters and project overrides. Absent pairs store actor_kind generic and an empty actor_id. Keep IDs case-sensitive.

2. Resolve syntactically valid kinds once per batch from ApiKeyPrincipal.projectId() through ActorKindService.resolve. Enforce key type and PUBLIC allowed Origin before insert. Add invalid_actor_kind, unknown_actor_kind, actor_kind_forbidden, invalid_actor_context and invalid_activity_window to I/validation/RejectionCode.java. Reuse invalid_actor_id. Preserve indices and independent metric acceptance.

3. Apply declared validators in new I/validation/ActorContextValidator.java. Require Minecraft UUID, server and player_name, rejoin_grace_ms 0–300000 on player.join and network.join, bounded backend names (1–64 characters) in to_server on network.join and network.switch and from_server on network.switch and network.quit, integer backend heartbeat/quit 0 ≤ active_ms ≤ window_ms ≤ 300000 and quit reason. Permit bounded join_host and platform (java or bedrock) only on network.join. Enforce layer=direct or proxy there, backend for player.* and proxy for network.heartbeat/quit/switch. Proxy presence has no activity window. Normalize to lowercase ASCII DNS without port or trailing dot, reject IP literals, malformed values and forwarding payloads. Web utm_source only on page_view. Reserve country for server enrichment on both entry types. Validate prism.actor_traits as an attributed full flat snapshot with UUIDv7 trait_revision, never activity.

4. Keep 500 combined items, 1 MiB decompressed, 64 scalar properties, 128-character keys, 1024-character strings, sent_at correction, 7d past and 1h future. Keep v4/v7 batch tokens stable. Update scripts/seed-dev.sh, benchmarks/seed/sql.ts and benchmarks/k6/lib/data.js for explicit generic pairs, including intentionally invalid vectors. Preserve legitimate unattributed events.

5. Extend T/analytics/ingest/controller/IngestEndpointTests.java and T/OpenApiSpecTests.java. Update R/mcp/guide/instrumenting.md for the pair rules (mcp-sync: rules, MCP changes). Run the API workflow (rules: API changes) so backend/openapi.json includes the new field.

## Acceptance checks

Named tests (`IngestEndpointTests`, `ActorContextValidatorTests` (new), `OpenApiSpecTests`) cover:
- the same ID under two kinds and under another project, stored with their kinds;
- secret and public keys, wrong Origin, unknown kind, malformed pair, both-absent and one-absent pairs;
- exact boundaries of every bound in task 4, invalid trait snapshot and same-batch replay;
- archived project, mixed indices, and internal events;
- `actor_kind` appears in backend/openapi.json with its documented example.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-06a-api.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.analytics.ingest.*' --tests 'cc.fascinated.prism.OpenApiSpecTests' > "$TMPDIR/gradle-06a-ingest.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-06a-mcp.log" 2>&1)
rg -n 'actor_kind|invalid_actor_kind' backend/src/main/java scripts/seed-dev.sh benchmarks/k6/lib/data.js
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-06a-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-06a-build.log"
```

## Hand-off

POST /api/v1/ingest requires actor_kind with actor_id; a join alone carries join_host. All raw properties stay in events.properties. Producers in this repo keep sending generic pairs until 06c.
