# 43 · Alert rules and evaluation

## Purpose

Persist bounded structured threshold rules. Evaluate TPS and player-drop rules with durable notifications. This is a later-phase step.

## Prerequisites

Merge [42](42-annotations.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`.

## Out of scope

Game-specific tables, storing computed analytics, bulk actor ingestion, unscoped lookups and changes to old migrations.

Unscoped service queries, arbitrary webhook destinations, new rate limiting and storing raw history.

## Context

Human rules can reference a server UUID and metric, never raw SQL. Only authorized project members may receive notifications.

```bash
set -e
ls backend/src/main/resources/db/migration/postgres | sort -V | tail -n 1
```

A/metadata/repository/AlertRuleRepository.java owns structured rules. B/platform/mail/Mailer.java schedules mail within a transaction. QueryService.query takes a user, project and QueryRequest.

## Tasks

1. Create R/db/migration/postgres/V<next>__alert_rules.sql for alert_rules only, where <next> is the next free Postgres number at merge (00-index). Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and name text, query jsonb, condition jsonb, enabled boolean, recipient_id uuid, last_evaluated_at timestamptz nullable and state text. Add UNIQUE(project_id,name) and recipient FK to users(id) and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

2. Create A/metadata/model/AlertRuleRow.java and A/metadata/repository/AlertRuleRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

3. Create A/metadata/{controller/AlertRuleController,service/AlertRuleService,dto/AlertRuleRequest,dto/AlertRuleResponse}.java for /api/v1/projects/{projectId}/alert-rules. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/alert-rules.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

4. Validate source metrics, scalar bounded windows, persistent low TPS or online-count decrease versus a complete previous window, observation duration, cooldown and missing-data state. Store no telemetry. Reject unauthorized recipients and dangling server filters.

5. Extend A/game/minecraft/server/service/MinecraftServerDeletionService.java to remove rules scoped to deleted servers through AlertRuleService. Add F/components/project-settings/alerts.tsx to F/routes/_app/$orgSlug/$projectSlug/settings.tsx with bounded selectors, current state, empty and failure handling.

6. Create T/analytics/metadata/controller/AlertRuleEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

7. Apply the API workflow (rules: API changes).

8. Add A/metadata/task/AlertTasks.java and A/metadata/service/AlertEvaluator.java using db-scheduler. Page enabled rules fairly. Recheck active project and recipient VIEW each time. Use Q/service/QueryService.java with the authorized recipient and stored bounded metric request. Reject unknown data as unavailable, never zero.

9. Evaluate completed fresh windows only. Require sustained low minecraft.tps or region_tps_min, or a configured percentage fall in minecraft.online against a nonzero previous window. Use server UUID equality. Apply cooldown and recovery via @Modifying CAS on revision and previous evaluation. Deduplicate scheduler retries.

10. Add B/platform/mail/MailTemplate.java entry and R/mail/{alert.html,alert.txt}. Queue Mailer.send in the same transaction as the state transition. Add T/analytics/metadata/service/AlertEvaluatorTests.java with fixed clocks and test email transport.

## Acceptance checks

Test invalid conditions, missing metrics, forged recipients, archived state, deletion and simultaneous edits.

Exercise threshold equality, stale metric, zero baseline, recovery, scheduler retry, lost permission, conflicting evaluation, archived server and authorized test mailbox.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name '*__alert_rules.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-43-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'alert_rules|AlertRuleRepository' backend/src/main
rg -n 'AlertEvaluator|alert_rules' backend/src/main
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-43-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-43-build.log"
```

## Hand-off

AlertRuleRow holds revision and transition state for one evaluator.

Alert state and notifications derive from existing structured metric reads.
