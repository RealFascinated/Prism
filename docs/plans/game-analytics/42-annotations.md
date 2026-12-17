# 42 · Annotations and chart markers

## Purpose

Manage manual restart, update and incident markers. Overlay annotations and event markers on time charts. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) first. Annotations need no vote data.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`.

## Out of scope

Game-specific tables, storing computed analytics, bulk actor ingestion, unscoped lookups and changes to old migrations.

Stored display toggles, custom panel types, causality claims and adding timestamps to actor tables.

## Context

Human-edited annotations are small project metadata. High-volume lag and restart telemetry remains event data.

```bash
set -e
ls backend/src/main/resources/db/migration/postgres | sort -V | tail -n 1
```

F/lib/queries/annotations.ts exposes scoped manual markers. Ordinary event count queries can supply bucketed operational signals. F/components/time-series-chart.tsx renders shared charts.

## Tasks

1. Create R/db/migration/postgres/V<next>__annotations.sql for annotations only, where <next> is the next free Postgres number at merge (00-index). Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and occurred_at timestamptz, category text, label text and server_id uuid nullable. Add an index on (project_id,occurred_at) and scoped FK (project_id,server_id) to servers and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

2. Create A/metadata/model/AnnotationRow.java and A/metadata/repository/AnnotationRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

3. Create A/metadata/{controller/AnnotationController,service/AnnotationService,dto/AnnotationRequest,dto/AnnotationResponse}.java for /api/v1/projects/{projectId}/annotations. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/annotations.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

4. Bound the time range, number of markers and printable labels. Restrict category using declarative configuration. Validate server ownership and delete associated manual markers in A/game/minecraft/server/service/MinecraftServerDeletionService.java through AnnotationService.

5. Use bounded VIEW range reads, audit mutations and give active settings editors creation controls in F/components/games/minecraft/server-detail.tsx. Never infer incident cause from correlation.

6. Create T/analytics/metadata/controller/AnnotationEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

7. Apply the API workflow (rules: API changes).

8. Add F/lib/chart-markers.ts to align bounded GET annotations by time and server to the displayed range. Request event counts by interval for declared restart, lag and event names via gameAnalyticsQuery. Keep actual timestamps distinct from bucket starts. Collapse crowded markers with accessible labels.

9. Extend F/components/time-series-chart.tsx and F/components/games/minecraft/{online-histogram,server-detail}.tsx with a local visibility control and marker layer. Keep it outside definitions. Render the underlying chart independently on loading, failure, missing marks and stale data.

10. Add F/lib/chart-markers.test.ts covering overlapping timestamps, time-zone display, selection changes, truncation, private notes and escaping user text.

## Acceptance checks

Verify archived access, deleted server cleanup, cross-project attempts and adjacent half-open ranges.

Verify local visibility resets on navigation and shared schema is byte-for-byte unchanged.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name '*__annotations.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-42-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'annotations|AnnotationRepository' backend/src/main
rg -n 'chart-markers|annotations' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-42-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-42-build.log"
```

## Hand-off

AnnotationResponse carries occurred_at, category, label and optional server_id.

Annotations are presentation overlays for existing charts.
