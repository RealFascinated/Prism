# 44 · Actor notes, tags and watchlists

## Purpose

Add manually authored profile notes. Attach bounded manual tags to selected profiles. Keep explicit private watchlist membership. This is a later-phase step.

## Prerequisites

Merge [38](38-profiles-leaderboards.md), [43](43-alerts.md) first.

Follow [00-rules.md](00-rules.md). Read AGENTS.md and `.claude/skills/run-gradle/SKILL.md`, `.claude/skills/db-migration/SKILL.md`, `.claude/skills/api-endpoint/SKILL.md`.

## Out of scope

Game-specific tables, storing computed analytics, bulk actor ingestion, unscoped lookups and changes to old migrations.

## Context

Only a member’s manually submitted note creates a row. Profiles remain ClickHouse snapshots.

```bash
set -e
ls backend/src/main/resources/db/migration/postgres | sort -V | tail -n 1
```

Tags are a few staff-entered labels per profile. They are distinct from automatic traits and segmentation.

Watchlists hold only deliberate manual choices. No analytical query should scan these rows.

## Tasks

1. Create R/db/migration/postgres/V<next>__actor_notes.sql for actor_notes only, where <next> is the next free Postgres number at merge (00-index). Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and kind text, actor_id text, author_id uuid nullable referencing users(id) ON DELETE SET NULL and body text. Add an index on (project_id,kind,actor_id) and FK (project_id,kind) to actor_kinds(project_id,kind) and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

2. Create A/metadata/model/ActorNoteRow.java and A/metadata/repository/ActorNoteRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

3. Create A/metadata/{controller/ActorNoteController,service/ActorNoteService,dto/ActorNoteRequest,dto/ActorNoteResponse}.java for /api/v1/projects/{projectId}/actor-notes. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/actor-notes.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

4. Bind kind and exact ID in the scoped API. Limit body size, escape output and audit changes without note text. Add a paginated section to F/components/games/minecraft/actor-profile.tsx. Retain author attribution and block nonmember writes.

5. Create T/analytics/metadata/controller/ActorNoteEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

6. Apply the API workflow (rules: API changes).

7. Create R/db/migration/postgres/V<next>__actor_tags.sql for actor_tags only, where <next> is the next free number after task 1's file. Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and kind text, actor_id text and tag text. Add UNIQUE(project_id,kind,actor_id,tag) and FK (project_id,kind) to actor_kinds(project_id,kind) and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

8. Create A/metadata/model/ActorTagRow.java and A/metadata/repository/ActorTagRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

9. Create A/metadata/{controller/ActorTagController,service/ActorTagService,dto/ActorTagRequest,dto/ActorTagResponse}.java for /api/v1/projects/{projectId}/actor-tags. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/actor-tags.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

10. Enforce 32 printable characters and a small transactional per-profile bound. Render editor and read-only chips in F/components/games/minecraft/actor-profile.tsx. Never feed tag rows into an aggregate or populate them on ingest.

11. Create T/analytics/metadata/controller/ActorTagEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

12. Create R/db/migration/postgres/V<next>__watchlist_entries.sql for watchlist_entries only, where <next> is the next free number after task 7's file. Use id uuid PK default uuidv7(), project_id uuid NOT NULL referencing projects(id) ON DELETE CASCADE, revision bigint NOT NULL default 1, updated_at timestamptz and owner_id uuid referencing users(id) ON DELETE CASCADE, kind text, actor_id text and list_name text. Add UNIQUE(project_id,owner_id,list_name,kind,actor_id) and FK (project_id,kind) to actor_kinds(project_id,kind) and index every foreign key. Use explicit nullability and CHECK constraints for bounded fields.

13. Create A/metadata/model/WatchlistEntryRow.java and A/metadata/repository/WatchlistEntryRepository.java. Use JpaRepository, project-qualified reads and @Modifying writes guarded by project_id, resource key and expected revision. Reject lost updates with version_conflict. Resolve the project type from ProjectRow on every request.

14. Create A/metadata/{controller/WatchlistEntryController,service/WatchlistEntryService,dto/WatchlistEntryRequest,dto/WatchlistEntryResponse}.java for /api/v1/projects/{projectId}/watchlists. Add bounded VIEW list and detail, active EDIT_SETTINGS create, update and removal with CSRF. Reject cross-project IDs. Audit via B/platform/audit/service/AuditService.java. Add F/lib/queries/watchlists.ts and entries to F/lib/queries/keys.ts with project-qualified invalidation.

15. Further restrict every operation to the authenticated owner with current project access. Reject owner overrides. Remove entries on membership loss. Add F/components/games/minecraft/profile-watchlist.tsx to F/components/games/minecraft/actor-profile.tsx and test one user cannot see another user’s list.

16. Create T/analytics/metadata/controller/WatchlistEntryEndpointTests.java covering migration startup, validation, archived reads, owner permissions, forged project, two tenants with the same key, conflicts and cascade.

## Acceptance checks

Check HTML escaping, no note rows after ingest, duplicate IDs across projects and authorization.

Exercise concurrent additions, duplicate labels, same ID across kinds and project cleanup.

Check two members of one project, project deletion, revoked access, manual removal and absent automated inserts.

```bash
set -e
docker compose -f docker/compose.dev.yml up -d
test "$(find backend/src/main/resources/db/migration/postgres -name '*__actor_notes.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew exportOpenApi > "$TMPDIR/gradle-44-api.log" 2>&1)
(cd frontend && bun run generate:api)
(cd frontend && bun run typecheck && bun run lint && bun test src && bun run build)
rg -n 'actor_notes|ActorNoteRepository' backend/src/main
rg -n 'actor_tags|ActorTagRepository' backend/src/main
test "$(find backend/src/main/resources/db/migration/postgres -name '*__actor_tags.sql' | wc -l)" -eq 1
rg -n 'watchlist_entries|WatchlistEntryRepository' backend/src/main
test "$(find backend/src/main/resources/db/migration/postgres -name '*__watchlist_entries.sql' | wc -l)" -eq 1
(cd backend && flock "$TMPDIR/gradle.lock" ./gradlew build > "$TMPDIR/gradle-44-build.log" 2>&1)
tail -n 80 "$TMPDIR/gradle-44-build.log"
```

## Hand-off

ActorNoteResponse is manual project content. It is unavailable to analytical joins.

ActorTagResponse supports individual profile decoration.

WatchlistEntryResponse is scoped to one current owner and project.
