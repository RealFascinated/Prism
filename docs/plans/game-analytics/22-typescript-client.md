# 22 · TypeScript client and browser tracker for actors

## Purpose

Ship the typed TypeScript actor and metric wire contract. Track consented first-party web visits across tabs.

## Prerequisites

Merge [14](14-geography.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Browser automation, SDK publication and retaining the bare-ID API.

Fingerprinting, identity inference, SSR side effects, collecting full URLs and erasing accepted data.

## Context

U/point.ts currently truncates bare actorId in lenient mode. U/wire.ts omits accepted_metrics and overflowed_metrics. The ingest contract uses actor_kind with actor_id, or neither. PUBLIC browsers never send client_ip.

Web preset uses page_view, web.interaction and web.heartbeat with a 30-minute inactivity gap. PUBLIC requests require an allowed Origin. The backend alone derives country for enabled web deployments.

## Tasks

1. Create U/actor.ts exporting new Actor(kind:string,id:string) with readonly fields, kind regex ^[a-z][a-z0-9_]{0,31}$ and nonblank case-sensitive id ≤1024. Replace actorId in U/point.ts with actor?: Actor. Validate both even in lenient construction, never coerce or truncate identity. Export from U/index.ts.

2. Update U/{client,wire,limits}.ts to copy snapshots and serialize the pair. Add traits(actor,snapshot): boolean for prism.actor_traits and one retry-stable UUIDv7 trait_revision. Expose accepted_metrics and overflowed_metrics. No public browser setter for the secret-only address.

3. Keep one bounded queue, newest-drop at capacity, combined 500 items and UTF-8 limit 1 MiB. Refresh sent_at while keeping batch UUID and event timestamps on retries. Retry only transport, 429 and 5xx with capped jitter. U/metrics.ts must reject reserved labels and report local excess without generating __overflow__.

4. Update clients/typescript/{package.json,bun.lock,README.md} for 0.3.0, clients/typescript/test/{client,contract,metrics}.test.ts against clients/test-vectors/actors.json, and .github/workflows/typescript-client.yml release checks. Update examples/minecraft-server/src/{backfill,index,simulation}.ts together to keep the temporary producer typed until retirement.

5. Run mcp-sync (rules: MCP changes).

6. Update the SDK snippets (rules: client releases).

7. Create U/browser.ts, extend U/{client,index}.ts with startBrowser({namespace,heartbeatMs:15000,idleMs:60000}): Promise<BrowserTracker> on a dedicated PUBLIC client. Expose actor: Actor|null, pageView(path), track(point without actor), traits(snapshot), optOut(), optIn() and stop(). No automatic startup.

8. Use project-namespaced first-party storage, crypto.randomUUID and Web Locks for creation and a single visible-tab heartbeat owner. No tracking without safe persistence and lock support. Emit visible path only, with explicitly permitted printable utm_source ≤128 on page_view. Never serialize raw query strings, fragments, addresses or inferred country.

9. Use trusted interactions to resume after idle. Release heartbeat ownership on hidden, pause on idle, integrate visibilitychange/pagehide keepalive and pageshow without duplicate listeners. Bound keepalive by encoded bytes. Persist and broadcast opt-out, cancel pending sends, clear unsent data and ID and stop timers. Opt-in generates a new ID. stop() releases resources.

10. Create clients/typescript/test/browser.test.ts with fake tabs, locks, storage, clock and transport. Document lifecycle and consent in clients/typescript/README.md and R/mcp/guide/instrumenting.md.

## Acceptance checks

Assert lenient and strict rejection, immutable actor, retry identity, encoded bytes, mixed partial errors and metric cap. Check import without a browser.

Test blocked storage, server import, racing tabs, idle resume, bfcache restore, repeated start/stop, opt-out while sending, opt-in and no retained identifier across consent changes.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-22-mcp.log" 2>&1)
(cd clients/typescript && bun test && bun run typecheck && bun run build)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'actor_kind|overflowed_metrics' clients/typescript/src
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'startBrowser|optOut' clients/typescript/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-22-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-22-build.log"
```

## Hand-off

Public Actor, Point.actor and PrismClient.traits are browser-independent. The handwritten wire matches current OpenAPI.

BrowserTracker provides explicit web activity and a single heartbeat owner. Country lookup uses the trusted HTTP request.
