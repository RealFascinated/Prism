# Prism

Self-hosted event analytics. Clients send events to the ingest API, which stores them in ClickHouse. Orgs, projects, users and dashboards live in Postgres.

## Layout

Monorepo: `backend/` (Spring Boot, Java 25, Gradle), `frontend/` (TanStack Start, bun), `clients/` (generated clients), `docker/` (dev compose), `benchmarks/`, `examples/` (runnable client examples). Java package `cc.fascinated.prism`.

## Backend code rules

- Domain packages (`identity`: auth, user, apikey, invite, access; `tenancy`: org, project; `analytics`: ingest, query, dashboard, usage, clickhouse, registry; `platform`: mail, storage, audit, monitoring) each holding feature packages, plus a top-level `common` package split by concern (`exception`, `security`, `time`, `config`, `web`, `validation`). Anything reusable goes into `common`; never duplicate a helper across features. Check `common` before writing a new one.
- Tests mirror the main packages. Shared Testcontainers setup and fixtures live in `src/test/java/.../support/`.
- Utility classes are `final` with static methods and no constructor. Never write an empty `private Foo() {}`.
- Comments: either a complete Javadoc or nothing; never mix styles. A Javadoc has a what/why description, `@param` for every parameter, `@return` when the result isn't obvious and `@throws` for `ApiException` cases that matter. No `//` line comments, except a trailing inline note inside a method body explaining a genuinely non-obvious why; never a `//` above a method that has (or should have) a Javadoc, fold the reason into the Javadoc. No blank line before the closing `*/`. Trivial items (plain DTO records, obvious methods, `main`) get no comment. This narrows the global doc-comment rule for this project, and it applies to TypeScript (TSDoc) and every other language in the repo too: never a doc comment that only restates the name or type (`/** Options for createFoo. */` above `FooOptions`, `/** The user. */` above `User`); exported types, interfaces, constants and obvious functions get none. Document only what the name and signature cannot say (a constraint, a unit, a surprising behaviour, why).
- Indent with tabs (4 for Java, 2 for TS), braces on every `if`/`else`/loop, full descriptive names (no `e`, `res`, `req`, `ctx`).
- Errors are RFC 9457 problem+json with a stable `code`, thrown as `ApiException` and rendered by the global handler.
- User-facing text (OpenAPI summaries and descriptions, problem-detail titles and details, validation messages, and every string in the website: labels, headings, help text, empty states, toasts, errors) tells the caller only what they need to use or fix the request: what the endpoint does, what to send, what went wrong. It never explains internals (storage, frameworks, tables, race handling, why a design was chosen). Keep it short and in plain words; internal reasoning belongs in the code Javadoc.
- OpenAPI docs: never restate in a description what the spec already expresses (status codes, error codes, headers, required fields, types). Declare those as `@ApiResponse`, `@Parameter` or `@Schema` and let the spec show them. A summary is a short phrase; add a description only for something a caller could not read from the spec.

## Decisions to respect

- No fallbacks, no compatibility shims, no dual paths. Never edit an existing migration and never reset dev volumes (`down -v`): every schema change, Postgres (Flyway) or ClickHouse (in-house migrator), is a new numbered migration file.
- Any change to the dashboard definition shape bumps `schema_version` (schema `const`, `DashboardMigrator.CURRENT_VERSION`, frontend `DASHBOARD_SCHEMA_VERSION`) and adds a `DashboardMigration` step.
- No application-level caching and no rate limiting for now (revisit after baseline benchmarks). Dragonfly (Redis protocol) is only for auth lockouts.
- Postgres via Spring Data JPA (entities + `JpaRepository`, `ddl-auto: validate`, Flyway owns the schema); atomic updates as `@Modifying` queries.
- Properties are native ClickHouse JSON only: no slot columns, no promotion. No `session_id`. No actor aliasing, no public dashboards, no per-actor erasure.
- Dashboard queries are the structured query object compiled to SQL by the query layer; never raw user SQL. Every query is scoped by `project_id` from the session, never from the request body.
- ClickHouse schema changes go through the in-house migrator (`db/migration/clickhouse/`, one statement per file). Postgres changes go through Flyway (`db/migration/postgres/`).
- Changes to the clients' public API, package names or versions (`clients/typescript`, `clients/java`) also update the install and usage snippets in `frontend/src/components/project/getting-started.tsx` (npm package, Maven repository, dependency version).
- Changes that affect what the MCP server exposes (tools, scopes, guide, limits, definition or query model) follow the `mcp-sync` skill.
- The API is code-first (springdoc). After changing endpoints or DTOs, regenerate `backend/openapi.json` with the `exportOpenApi` Gradle task; the build fails if it is stale.

## Testing rules

A test exists only if you can name a concrete failure it catches that no other test catches. Before adding one, check the existing tests for the same behaviour; extend or replace instead of adding. Delete or trim a test in the same change that makes it redundant.

- Test behaviour that can break for users or corrupt data: branching and edge cases, boundaries, permission and project/org scoping, query and replay correctness against the real database, migrations that move data, error contracts callers rely on, concurrency and locking, and a regression test for every confirmed bug (name it `regression...`).
- One canonical test per shared behaviour (auth, CSRF, validation, pagination, error shape). Never repeat it per endpoint; add an endpoint test only for a rule specific to that endpoint.
- Use the cheapest layer that catches the bug: a plain unit test for pure logic, the real database for SQL and persistence, an endpoint test for wiring. Do not cover the same path at two layers.
- Fold near-identical cases (per field, role, status or enum value) into one parameterized test with the few cases that hit distinct branches.
- Never write tests that: assert a mock or stub was called or returns what the test stubbed; restate the implementation (the same constant, SQL text, message wording, header, class name or JSON field order in the assertion); cover getters, setters, records, enums, DTOs, builders, mappers without logic, or annotation-driven validation; test framework or library behaviour (Spring, JPA, Jackson, zod, TanStack, `Intl`); are smoke tests with no meaningful assertion (`assertNotNull`, no exception, `size() > 0`); pin a refactor or a removed feature; or assert many unrelated things in one test.
- Compare golden SQL text only when the text itself is the behaviour; otherwise run the query against the real database and assert the rows.
- Tests must be fast: share containers and Spring contexts through the support classes, isolate with unique ids or truncation, never `Thread.sleep` or poll when a deterministic trigger or a small test property exists.
- A step's "tests" list names scenarios to consider, not a quota: write only the ones that pass the rules above.

## Working rules

- Verify against the real databases: run the dev compose stack and `./gradlew build` (Testcontainers) before calling work done.
- Long commands (gradle builds, docker): run them with the Bash tool's `run_in_background` and wait for its completion notice, or run in the foreground with a timeout. Never wait with `while pgrep -f "<command text>"; do sleep ...`: `pgrep -f` matches the waiting shell itself, so the loop never ends. If you must poll, track the PID (`kill -0 $PID`) or the log file, with a deadline.
- Do not commit unless asked. Commit messages: `type(app): lowercase summary`.
