# 20 · Java client: actors, server registration and delivery health

## Purpose

Replace bare Java actor IDs and protect transient entry fields. Unify bounded delivery, accounting and connection health.

## Prerequisites

Merge [14](14-geography.md), [16](16-servers-domains.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Compatibility overloads, server APIs, per-server country databases, aliases and publishing.

Plugin messages, test events as probes, synchronous tick drains and logging request bodies.

## Context

clients/java/build.gradle.kts filters backend/openapi.json via filterIngestSpec and a second generator model list. J/Point.java has a String actorId and lenient construction. New ingest requires both fields or neither. The client root project name is prism-client.

J/PrismClient.java has queuePoint, runWorker, sendBatch, stats, flush and close. A successful HTTP response can include indexed rejections and overflowed metrics. API acknowledgment precedes the event flush.

## Tasks

1. Set clients/java/build.gradle.kts version 0.3.0. Regenerate IngestControllerApi and IngestEvent through Gradle. Check both allowlists. Never modify generated source. Create J/Actor.java record (String kind,String id) enforcing ^[a-z][a-z0-9_]{0,31}$ and nonblank opaque ID ≤1024 without truncation.

2. Replace identity in J/Point.java with Actor actor and withActor(Actor). Update J/{PrismClient,IngestLimits}.java to serialize a complete pair or omit both. Copy mutable maps at offer. Merge defaults then enforce protected context, reject collision. Add boolean traits(Actor,Map<String,Object>) for prism.actor_traits full snapshots with one UUIDv7 trait_revision per offer retained across retries.

3. Add J/ClientIp.java, a redacted wrapper for an optional write-only client address, and a PrismClient.queueWithClientIp(Point,ClientIp) path into the same queue. The wire field is client_ip, SECRET-only. The client does not check event names; ingest decides which events accept it. Never put it in properties, exception text, durable queues or debug output. Free sensitive buffers on completion. Ensure generated request objects containing the transient field cannot reach generic logging or toString paths. Add sentinel tests for diagnostic and failure paths. The Minecraft entry builder that supplies it lives in clients/minecraft/common (step 23).

4. Update clients/java/src/test/java/cc/fascinated/prism/client/PrismClientTest.java, clients/java/README.md, .github/workflows/java-client.yml version checks and R/mcp/guide/instrumenting.md. Use clients/test-vectors/actors.json.

5. Create J/{ServerRegistration,ServerIdentity}.java. Generate random UUIDv7 identifiers using the shared revision generator. Add PrismClient.registerServer(ServerRegistration) for async SECRET PUT /v1/servers/{id}/registration with name, software, plugin_version and game_version when applicable. Synchronize the path and schema with OpenAPI via a contract test alongside PrismClientTest.java. Keep the ingest-only generator isolated. Reuse the client transport, redact credentials, return a typed asynchronous registration result, never count registrations as analytics items.

6. Run mcp-sync (rules: MCP changes).

7. Update the SDK snippets (rules: client releases).

8. Use one bounded queue (10000 default), drop newest on full and preflight encoded request bytes ≤1 MiB and ≤500 combined items. Preserve batch UUID and item times, refresh sent_at per attempt. Retry transport, 429 and 5xx only via capped exponential jitter. Never replay indexed failures. Add closeAsync() bounded by closeTimeout with explicit abandonment accounting.

9. Create J/delivery/{DeliveryCounts,DeliveryStats,DeliveryError}.java. Share counters with J/PrismStats.java. PrismClient.deliveryStats() returns immutable event and metric counts for sent, failed, retries, queued, inFlight, dropped and enqueued plus lastSuccessAt, lastErrorAt, sanitized lastError, apiVersion v1 and server overflow. Count accepted as sent, exhausted and rejected items as failed, item reattempts separately, local refusals as dropped.

10. Add J/delivery/{ConnectionState,ConnectionHealth,ConnectionHealthListener,DeliveryMonitor}.java. Expose PrismClient.health(), Builder.healthListener and isolated onChange callbacks with state, changedAt, lastSuccessAt, lastError, nextAttemptAt. Support NOT_CONFIGURED before client construction, CONNECTING until real response, OK on recovery. Map 401/denied 403 to UNAUTHORIZED, project_archived to PROJECT_ARCHIVED, setup kind errors to SETUP_REQUIRED, DNS/TLS/timeouts to UNREACHABLE, 404 to INVALID_URL, 429/5xx to TEMPORARILY_UNAVAILABLE. Indexed errors are never auth failures. Feed typed server registration results from PrismClient.registerServer into the same monitor.

11. Share one retry deadline. Discard rejected auth/setup batches, probe next real queued batch after 60 s doubling to 5 min. After transient retries wait 30 s doubling to 5 min. Allow one probe even at saturation. Recovery clears active fault and preserves history. Add clients/java/src/test/java/cc/fascinated/prism/client/DeliveryMonitorTest.java with fake clock and local HTTP faults.

## Acceptance checks

Inspect wire shape, omitted pair, lenient invalid ID, UUID revision stability, collision refusal, secret and client_ip redaction. Verify no Paper or Velocity dependency.

Verify separate event/metric counts, mixed failures, overflow, UTF-8 size, finite shutdown, one probe at a time, recovery, queue full, no secret or address in errors and no busy loop.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-20-mcp.log" 2>&1)
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-20-client.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'queueWithClientIp|withActor|actor_kind' clients/java/src
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'DeliveryMonitor|deliveryStats|closeAsync' clients/java/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-20-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-20-build.log"
```

## Hand-off

Actor, Point.withActor, PrismClient.traits and queueWithClientIp are public 0.3.0 contracts. API base ends at /api.

Base Java owns connection decisions, retry, shutdown and immutable delivery snapshots for every adapter.
