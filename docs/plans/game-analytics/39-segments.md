# 39 · Store bounded reusable segment predicates

## Purpose

Store bounded reusable segment predicates. This is a later-phase step.

## Prerequisites

Merge [33](33-release-rehearsal.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Game-specific tables, storing computed analytics, bulk actor ingestion, unscoped lookups and changes to old migrations.

## Context

Segment definitions are editable configuration. Matching membership is evaluated in ClickHouse.

```bash
set -e
ls backend/src/main/resources/db/migration/postgres | sort -V | tail -n 1
```

## Tasks

1. Create R/db/migration/postgres/V<next>__saved_segments.sql for saved_segments only, where <next> is the next free Postgres number at merge (00-index). Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and name text, kind text and predicate jsonb. Add UNIQUE(project_id,name) and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

2. Create A/metadata/model/SegmentRow.java and A/metadata/repository/SegmentRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

3. Create A/metadata/{controller/SegmentController,service/SegmentService,dto/SegmentRequest,dto/SegmentResponse}.java for /api/v1/projects/{projectId}/segments. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/segments.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

4. Create Q/compiler/SegmentCompiler.java for a bounded typed AST of event counts, first-day event occurrence, date ranges, declared scalar equality and presence/absence. Validate with Q/config/QueryProperties.java. Reject arbitrary expressions. Store no member IDs. Scope every inner set by project and kind.

5. Extend Q/dto/QueryRequest.java and Q/service/QueryService.java with an API-only segment membership predicate for actor counts. Resolve the authorized revision and bind predicates into ClickHouse. Explicitly disallow this shape in dashboard validation. Document endpoint-only limits in R/mcp/guide/actors.md.

6. Create T/analytics/metadata/controller/SegmentEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

7. Apply the API workflow (rules: API changes).

8. Run mcp-sync (rules: MCP changes).

## Acceptance checks

Compare positive and complement groups including zero-event actors, malformed predicates, changed revisions and two tenants.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name '*__saved_segments.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-39-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-39-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'saved_segments|SegmentRepository' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-39-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-39-build.log"
```

## Hand-off

SegmentCompiler supplies stable baseline predicates with mutually exclusive complement membership.
