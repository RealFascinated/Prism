# Prism

Self-hosted event analytics. Clients send events to the ingest API, which stores them in ClickHouse. Orgs, projects, users and dashboards live in Postgres. The design lives in `plans/overview.md` and `plans/schemas.md`; read the relevant section before changing behaviour, and update the plan in the same change when a decision changes.

## Layout

Monorepo: `backend/` (Spring Boot, Java 25, Gradle), `frontend/` (TanStack Start, bun), `clients/` (generated clients), `docker/` (dev compose), `benchmarks/`, `plans/`. Java package `cc.fascinated.prism`.

## Backend code rules

- Feature packages (`ingest`, `clickhouse`, later `auth`, `dashboard`, ...) plus a `common` package split by concern (`exception`, `security`, `time`, `config`, `web`, `validation`). Anything reusable goes into `common`; never duplicate a helper across features. Check `common` before writing a new one.
- Tests mirror the main packages. Shared Testcontainers setup and fixtures live in `src/test/java/.../support/`.
- Utility classes are `final` with static methods and no constructor. Never write an empty `private Foo() {}`.
- Comments: either a complete Javadoc or nothing; never mix styles. A Javadoc has a what/why description, `@param` for every parameter, `@return` when the result isn't obvious and `@throws` for `ApiException` cases that matter. No `//` line comments, except a trailing inline note inside a method body explaining a genuinely non-obvious why; never a `//` above a method that has (or should have) a Javadoc, fold the reason into the Javadoc. No blank line before the closing `*/`. Trivial items (plain DTO records, obvious methods, `main`) get no comment. This narrows the global doc-comment rule for this project.
- Indent with tabs (4 for Java, 2 for TS), braces on every `if`/`else`/loop, full descriptive names (no `e`, `res`, `req`, `ctx`).
- Errors are RFC 9457 problem+json with a stable `code`, thrown as `ApiException` and rendered by the global handler.

## Decisions to respect

- No fallbacks, no compatibility shims, no dual paths. Nothing is deployed yet, so change migrations in place and reset dev volumes (`docker compose -f docker/compose.dev.yml down -v`).
- No application-level caching and no rate limiting for now (revisit after baseline benchmarks). Redis is only for auth lockouts.
- Postgres via Spring Data JPA (entities + `JpaRepository`, `ddl-auto: validate`, Flyway owns the schema); atomic updates as `@Modifying` queries.
- Properties are native ClickHouse JSON only: no slot columns, no promotion. No `session_id`. No actor aliasing, no public dashboards, no per-actor erasure.
- Dashboard queries are the structured query object compiled to SQL by the query layer; never raw user SQL. Every query is scoped by `project_id` from the session, never from the request body.
- ClickHouse schema changes go through the in-house migrator (`db/migration/clickhouse/`, one statement per file). Postgres changes go through Flyway (`db/migration/postgres/`).
- The API is code-first (springdoc). After changing endpoints or DTOs, regenerate `backend/openapi.json` with the `exportOpenApi` Gradle task; the build fails if it is stale.

## Working rules

- Verify against the real databases: run the dev compose stack and `./gradlew build` (Testcontainers) before calling work done.
- Do not commit unless asked. Commit messages: `type(app): lowercase summary`.
