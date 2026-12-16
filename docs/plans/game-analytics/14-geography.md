# 14 · Resolve the country from the join IP

## Purpose

Operate one backend country database and continent mapping. Resolve transient entry addresses and browser geography at ingest.

## Prerequisites

Merge [03](03-project-types.md), [06a](06a-ingest-actor-kind.md) and [09](09-first-touch.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Plugin databases, additional providers, city, coordinates, storing continent or looking up actual users in tests.

Player addresses in properties, DTO logs, metrics, storage, errors or responses. No location inference from a Minecraft server’s HTTP connection.

## Context

Use MaxMind GeoLite2 Country `GeoLite2-Country.mmdb`, the only GeoIP source. MaxMind publishes updates twice weekly. It is not keyless: a free MaxMind account and license key are required, set by the admin as a secret. [Account and license key requirements](https://dev.maxmind.com/geoip/updating-databases/) add operational steps. Do not bundle the dataset.

I/controller/IngestController.java authenticates header or body before IngestService.ingest. B/common/web/ClientIpResolver.java accepts the configured header only from trusted peers (default CF-Connecting-IP). B/common/geo/CountryLookup.java handles both producers.

## Tasks

1. Add a pinned MMDB reader to backend/build.gradle.kts. Create B/common/geo/{CountryLookup,CountryDatabase,GeoProperties}.java. Configure prism.geo.enabled true (geography is on by default; owners can turn it off), directory /var/lib/prism/geo and prism.geo.license-key (secret, no default, stored like the backend's other secrets) in R/application.yml. Open only the validated country MMDB. Return an optional uppercase ISO 3166-1 alpha-2 country for public addresses. Unknown, reserved, private, loopback, missing or expired database gives empty. Never log input, decoded records or lookup exceptions containing addresses.

2. Create B/platform/monitoring/GeoDatabaseTasks.java using db-scheduler. Without a license key, do nothing and report the key as missing. Otherwise fetch the current GeoLite2-Country tar.gz via fixed HTTPS MaxMind hosts with HTTP basic auth (account id and license key) on first enabled start and weekly version checks, once per shared volume. Bound time, compressed and expanded bytes. Validate published checksum, format, edition and age, atomically replace country.mmdb and swap readers after draining. Reject invalid files, expose refresh failures and mark expired after 45 days. Never log the key or the authenticated URL, and never contact a per-IP service.

3. Add a persistent writable geo volume example and the MaxMind license key setting to docs/deploy.md and document a host directory override for dev. docker/compose.dev.yml runs dependencies separately. Document permissions for backend/Dockerfile runtime, multi-instance shared-volume reload.

4. Add B/platform/monitoring/{GeoStatusController,GeoStatusResponse}.java following MetricsController.java admin authorization. GET /api/v1/admin/geo returns enabled, availability, edition build date, last refresh and sanitized error. Availability reads "license key missing" when no key is set. The key is never returned. Wire F/lib/queries/admin.ts and F/routes/_app/admin/metrics.tsx. Show the credit line ("This product includes GeoLite2 data created by MaxMind") only in this admin geography status and docs/deploy.md. Curated pages, dashboards and exports carry no provider text.

5. Add R/geo/continents.json and B/common/geo/Continents.java for a versioned ISO code to seven-continent mapping, territories assigned once. Compile a bound mapping expression before ranking. Create T/common/geo/CountryLookupTests.java and T/platform/monitoring/GeoDatabaseTests.java with synthetic records and a local fake downloader.

6. Apply the API workflow (rules: API changes).

7. Add optional write-only client_ip on I/dto/IngestRequest.java IngestEvent, exclusively SECRET and accepted only on events whose pack-declared entry binding allows it (Minecraft: the network.join entry with layer direct or proxy). Jackson reads it as WRITE_ONLY and springdoc hides it, so it never appears in responses or examples. Reject PUBLIC, wrong event, property aliases, caller country on managed entry events and malformed input as indexed invalid_actor_context without echo. Keep generic custom country properties outside these managed contracts. Update T/OpenApiSpecTests.java.

8. Extract strict numeric IPv4 and IPv6 parsing into B/common/web/IpLiterals.java shared with ClientIpResolver. Reject hostnames, ports, zones and ambiguous forms without DNS. I/validation/ActorContextValidator.java resolves in memory once, inserts only country when known, and discards the address before ValidatedEvent. Keep the 64-property bound including enrichment. No raw address on any writer or durable queue. Only the explicit client_ip field supplies a player address. A SECRET request's own peer address is never used as a player's.

9. Pass a request-scoped lookup into I/service/IngestService.java for authenticated PUBLIC web page_view only via ClientIpResolver.resolve(request). ClientIpResolver must return empty, never the peer address, when the configured header is absent or the peer is untrusted; a test pins this. Enable only with configured web geography. SECRET web has no browser address. No address on heartbeat, quit, trait or switch. Unknown/private/loopback, disabled and missing MMDB yield absent country without rejection.

10. Update clients/typescript/src/wire.ts for the wire field only. Review generated Java IngestEvent stringification and request logging, exclude raw payloads from diagnostics. Update R/mcp/guide/instrumenting.md, docs/deploy.md and T/analytics/ingest/controller/IngestEndpointTests.java. Inspect response, debug logs, audit, rejection, ClickHouse JSON and registry using synthetic sentinel addresses. Add client_ip to exhaustive eventFields in clients/typescript/test/contract.test.ts.

11. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Verify no download disabled, concurrent refresh, truncated gzip, expiry, atomic swap, IPv4/IPv6, unknown, Europe/Africa/North America groupings and admin-only health. Confirm the credit appears only in the admin geography status and docs/deploy.md, and that turning geo off stops downloads and lookups.

Named tests: `cc.fascinated.prism.analytics.ingest.controller.IngestEndpointTests`, `cc.fascinated.prism.common.web.ClientIpResolverTests` and `cc.fascinated.prism.common.geo.ClientIpSentinelTests` (new). They cover public spoofing, trusted and untrusted headers, SECRET v4/v6, private addresses, wrong layer, full properties and lookup failure. Each test sends a unique sentinel address and asserts it never appears in: logs at DEBUG, ProblemWriter and error bodies, springdoc examples and backend/openapi.json, the generated Java client's toString, MCP output, or stored rows (events JSON, actor_first_touch). A sentinel test also drives the Minecraft entry path with the server's own peer address set to a different value, and asserts that value is never stored as the player's. A missing country produces Unknown in actor_first_touch.

The sentinel rule is the one in 00-rules (Geography).

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-14-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'CountryLookup|country.mmdb|GeoLite2' backend/src/main frontend/src docs/deploy.md
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.common.geo.*' --tests 'cc.fascinated.prism.common.web.ClientIpResolverTests' --tests 'cc.fascinated.prism.analytics.ingest.controller.IngestEndpointTests' > "$TMPDIR/gradle-14-sentinel.log" 2>&1)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-14-mcp.log" 2>&1)
(cd clients/java && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-14-client.log" 2>&1)
(cd clients/typescript && bun test && bun run typecheck && bun run build)
rg -n 'client_ip|CountryLookup' backend/src/main clients/typescript/src/wire.ts
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-14-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-14-build.log"
```

## Hand-off

CountryLookup resolves only a country. Continents supplies the sole static mapping. The backend needs one volume and one MaxMind account id and license key.

client_ip is a transient SECRET field that only the pack's declared entry events accept (Minecraft: network.join). country is an ordinary managed JSON property on network.join and web page_view. No SDK browser field is required.
