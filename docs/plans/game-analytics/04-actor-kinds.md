# 04 · Register actor kinds and edit their rules in settings

## Purpose

Provision actor kinds and stage rule revisions. Expose preset activation and rebuild status in project settings.

## Prerequisites

Merge [03](03-project-types.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`, `.claude/skills/mcp-sync/SKILL.md`.

## Out of scope

Session computation, actor IDs in Postgres, enabling types from other packs and silently replacing copied rules.

Custom rule designer, editing kind identity and game navigation.

## Context

Project type selects available presets through A/pack/PackRegistry.java. Generic is always enabled. The kind key, identity validation, partition and ingestion requirements must stay stable across revisions.

```bash
set -e
for version in 8; do test -z "$(find backend/src/main/resources/db/migration/postgres -name "V${version}__*.sql" -print)"; done
```

The pack lists offered presets. GET actor-kinds returns enabled keys, revision, pending flag and receipt progress. Creating a key uses expected_revision 0. The project admin holds EDIT_SETTINGS.

## Tasks

1. Add R/db/migration/postgres/V8__actor_kinds.sql. Create actor_kinds(id uuid PK default uuidv7(), project_id uuid FK projects ON DELETE CASCADE, kind text, rules jsonb, revision bigint default 1, pending_rules jsonb, receipt_until, built_at, history_from timestamptz, epoch bigint default 0, fenced boolean default false). Require identifiers, rules, revision, epoch and fence. Add UNIQUE(project_id,kind), kind syntax CHECK and INSERT SELECT of canonical generic v1 for every project. Test parity with the preset.

2. Create A/actor/model/ActorKindRow.java, repository/ActorKindRepository.java and service/ActorKindService.java within A/actor. Use JpaRepository and project-qualified @Modifying CAS. Add ensureGeneric(projectId) in P/service/ProjectService.java and B/platform/monitoring/InternalProjectProvisioner.java transactionally after creation. Resolve requested kinds once by project and set of names.

3. Create A/actor/controller/ActorKindController.java and A/actor/dto/{ActorKindRequest,ActorKindResponse}.java. Under /api/v1/projects/{projectId} add VIEW GET /actor-presets and /actor-kinds, active EDIT_SETTINGS PUT /actor-kinds/{kind} with expected_revision and exactly one of preset or complete rules. Copy pack data, validate custom rules with ActorRulesValidator, protect reserved keys and prevent weakening preset requirements. Use 0 for create.

4. Expose active revision, pending flag and progress. Stage rebuildable rule edits with CAS on revision and empty pending slot. Reject concurrent edits with version_conflict (409), invalid rules with invalid_actor_kind (400). Extend B/platform/audit/model/AuditAction.java and record settings changes without payloads. Update R/mcp/guide/instrumenting.md.

5. Create T/analytics/actor/controller/ActorKindEndpointTests.java for provisioning paths, races, scoped access, preset independence, invalid contracts and archived writes.

6. Apply the API workflow (rules: API changes).

7. Run mcp-sync (rules: MCP changes).

8. Create F/lib/queries/actors.ts and extend F/lib/queries/keys.ts for project-scoped GET actor-presets, actor-kinds and PUT actor-kinds/{kind} under /api/v1/projects/{projectId}. Use requireData and invalidate affected project queries after writes or version_conflict.

9. Add F/components/project-settings/actors.tsx to F/routes/_app/$orgSlug/$projectSlug/settings.tsx. List labels, allowed key types, activity, partition and acquisition keys. Show enabled, rebuilding and last covered time. Confirm activation of a selected preset, sending preset and expected_revision. Prevent duplicate submissions and writes on archived or read-only projects.

10. Create F/lib/queries/actors.test.ts for request bodies, conflict refresh and invalidation. Link the correct activation action from F/components/getting-started.tsx without showing secret values.

## Acceptance checks

Check a V7 upgrade, ordinary/internal projects, stale and simultaneous PUT, forbidden preset and valid custom rule. A pending edit leaves published rules unchanged.

Enable web in generic and minecraft in minecraft. Verify generic remains enabled, stale edits reload the server state, forbidden actions stay hidden and switching projects cannot retain a previous selection.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
for version in 8; do test "$(find backend/src/main/resources/db/migration/postgres -name "V${version}__*.sql" | wc -l)" -eq 1; done
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-04-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > "$TMPDIR/gradle-04-mcp.log" 2>&1)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'actor_kinds|actor-presets|ensureGeneric' backend/src/main
(cd mcp-eval && bun install && bunx tsc --noEmit && bun eval.ts --url http://localhost:8080 --project "$DEV_PROJECT_ID")
rg -n 'actorKindsQuery|actor-presets' frontend/src
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-04-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-04-build.log"
```

## Hand-off

ActorKindService.resolve(projectId,kinds) returns active rules keyed by kind. Null receipt means unbuilt. A pending revision becomes active only after complete replay.

actorKindsQuery(projectId) and actorPresetsQuery(projectId) expose enabled and offered data separately for the editor and pages.
