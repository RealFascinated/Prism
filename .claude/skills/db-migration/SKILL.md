---
name: db-migration
description: Use when changing the Prism database schema, i.e. adding, altering or dropping a Postgres table/column/index (Flyway) or a ClickHouse table/column/materialized view (in-house migrator), including events and the events_hourly rollup. Covers the new numbered migration file, entity/repository updates, tests and the build.
---

# Changing the database schema

Two stores, two migration folders under `backend/src/main/resources/db/migration/`.

## Hard rules (AGENTS.md)

- Every schema change is a **new** numbered file. `ls` the folder and take the next free `V<n>`; never edit or rename an applied migration.
- Never reset dev volumes (`docker compose down -v`). A bad migration is fixed by a further new migration.
- No fallbacks or dual paths: when a shape changes, migrate the data one-way in the same migration.

## Postgres (Flyway)

Folder: `postgres/` (today `V1__init.sql` to `V3__db_scheduler.sql`). File name `V<n>__<description>.sql`, snake_case.

1. Add the SQL. Conventions: `timestamptz`, `text` (not `varchar(n)`), `text` + `CHECK` for enums, `uuid` keys from `uuidv7()`, an index on every foreign key.
2. Update the JPA entity (`*Row.java`, e.g. `identity/user/UserRow.java`) and its `JpaRepository`. `ddl-auto: validate` fails startup if entity and schema disagree.
3. Atomic updates (counters, state flips, version bumps) are `@Modifying` queries on the repository (see `identity/user/UserRepository.java`), not read-modify-write.
4. Changing a column that holds dashboard definitions: also follow the `dashboard-definition` skill.

## ClickHouse (in-house migrator)

Folder: `clickhouse/` (today `V1__events.sql` to `V4__events_hourly_deduplication.sql`). Runner: `backend/src/main/java/cc/fascinated/prism/analytics/clickhouse/ClickHouseMigrator.java`; files must match `V(\d+)__.+\.sql`, applied versions are recorded in `schema_migrations`.

- **One statement per file.** Split a change into several numbered files (e.g. `ALTER TABLE` then `CREATE MATERIALIZED VIEW`).
- **Idempotent**: the DDL and the bookkeeping insert are not one transaction, so a crash re-runs the statement. Use `IF NOT EXISTS` / `IF EXISTS`.
- Event properties are native ClickHouse `JSON` only: no slot columns, no promotion of properties to columns.
- Rollup: `events_hourly` is fed by a materialized view (`V3__events_hourly_mv.sql`) and only sees rows inserted after the view exists. A change to `events` columns the rollup needs means new migrations for the rollup table and the view, and a decision on backfill. Check `QueryCompiler.answerableFromRollup` (`analytics/query/compiler/shared/QueryCompiler.java`): update the conditions when the rollup gains or loses what a query needs, otherwise queries read wrong or missing data.
- Replay safety: `events_hourly` has a deduplication window (`V4`); keep it in mind for any new rollup table.


## Tests

- Tests mirror main packages under `backend/src/test/java/cc/fascinated/prism/`. Shared Testcontainers (Postgres, ClickHouse) are in `support/IntegrationTestBase.java`; fixtures in `support/` (`EventFixtures.java`, `AccountFixtures.java`).
- Migrator behaviour: `analytics/clickhouse/ClickHouseMigratorTests.java`. Add or adjust tests covering the new column/table/query path; the app booting against the real containers also proves Flyway + `validate` pass.
- If endpoints or DTOs changed, regenerate `backend/openapi.json` with the `exportOpenApi` Gradle task (the build fails when stale).

## Verify

Run the full build against the real databases, in the background, and wait for the completion notice:

```
cd backend && flock $TMPDIR/gradle.lock ./gradlew build
```

Use the Bash tool with `run_in_background`. Never wait with `pgrep -f` loops. Do not commit unless asked; message format `type(app): lowercase summary`.
