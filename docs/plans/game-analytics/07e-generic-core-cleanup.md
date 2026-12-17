# 07e · Generic core cleanup

## Purpose

Make the generic core name no game value: streams, layers, event flags, pages and partition filters all come from the project-type pack or are named generically. Migrate the stored rules to the new keys in one step.

## Prerequisites

Merge [07d](07d-minecraft-server-package.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/db-migration/SKILL.md` and `.claude/skills/mcp-sync/SKILL.md`.

## Status

The code changes are already in the checkout from the generic-core cleanup commit. The Postgres rules rewrite migration is not numbered yet: take the next free Postgres number at merge (see [00-index](00-index.md)). Do not reuse a number from the reserved table.

## Out of scope

Wire event property names (`to_server`, `from_server`, `rejoin_grace_ms`, `server`), the Java SDK `ActivityWindow` class, the `entry-reporting` config key and curated-page "server filter" wording. These are protocol, SDK or UI names, not generic-core names.

## Context

Owner ruling of 2026-12-17: the generic core names no game value. The old-to-new name mapping is recorded in [CHANGELOG-consolidation.md](CHANGELOG-consolidation.md), not repeated here.

## Tasks

1. Streams are free pack slugs. The Minecraft pack declares `backend` (`movesPartition: false`) and `network` (`movesPartition: true`). The session builder and the query layer read only the slug and its flag.
2. Actor rule stream keys are `partitionTo`, `partitionFrom`, `grace` and `activity`. The rules validator rejects the old keys.
3. Session attributes use `first_partition` and `last_partition`, and partition rows use `context.partition`.
4. Pack events declare their fields as `transient` (SECRET, read at ingest and never stored) or `enriched` (derived at ingest). Layers are free strings each event declares. The pack flag that marks the first-activity event is `firstActivity`.
5. Each pack registers its own pages in its `pack.json`. `PackRegistry` scans `R/projecttypes/*/pack.json` at startup and the core keeps no page list.
6. The query `stream` is a free slug, validated against the streams the kind declares (steps 06c, 12, 13 and 15). The generic compiler names its server filter and dimension `partition`. MCP guide text describes `stream` the same way; follow the mcp-sync skill.
7. Rules rewrite: one one-way Postgres migration rewrites the stored rule JSON to the keys in tasks 1 to 4. It has no dual read. Its number is the next free one at merge.

## Acceptance checks

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
! rg -n 'toServer|fromServer|rejoinGrace|activityWindow|first_server|last_server|KNOWN_PAGE_IDS|BUILT_IN_TYPES' backend/src/main frontend/src clients
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-07e-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-07e-build.log"
```

Named tests: the pack registry tests (step 03) with a synthetic third pack that declares its own streams, flags and pages and loads unchanged; a stored-rules fixture that the rewrite migration converts; and a query with a `stream` slug the kind does not declare, which returns `invalid_query`.

## Hand-off

Steps after 07e use the new names only. ClickHouse V59 stays unused (see [28](28-server-deletion.md)).
