---
name: api-endpoint
description: Use when adding or changing a REST endpoint or request/response DTO in Prism's backend API. Covers package placement, ApiException errors, project scoping, OpenAPI annotations, tests, regenerating backend/openapi.json, the frontend queries and the clients, and the build.
---

# Adding or changing an endpoint or DTO

Read `AGENTS.md` first (backend code rules, decisions to respect).

## 1. Place the code

Under `backend/src/main/java/cc/fascinated/prism/<domain>/<feature>/` with `controller/`, `dto/`, `service/`, `model/`, `repository/` (example: `tenancy/project/`). Domains: `identity`, `tenancy`, `analytics`, `platform`. Reusable helpers go in `common/<concern>` (`exception`, `security`, `time`, `config`, `web`, `validation`); check there before writing one.

## 2. Controller and DTOs

Model on `tenancy/project/controller/ProjectController.java`:
- `@RestController`, `@RequestMapping("/api/v1")`, constructor injection, thin methods that call a service.
- `@Operation(summary = "Short phrase")`, `@SessionRequired` (`common/web`), plus `@CsrfHeader` on mutating methods, `@CurrentUser AuthenticatedUser currentUser` for the caller.
- DTOs are records in `dto/` (`CreateProjectRequest`, `ProjectResponse`) with Jakarta validation (`@Valid`, `@Size`, `@Pattern`, `common/validation`). Field messages are short and plain ("Name cannot be blank").
- Never expose entities; map to a response record.

## 3. Scoping and errors

- The project always comes from the path (`/projects/{projectId}/...`) and is checked against the caller through `AccessService` (`identity/access/service`), never from the request body. Every Postgres and ClickHouse query is filtered by that `project_id`.
- Fail with `throw new ApiException(HttpStatus.X, "stable_code", "Short plain detail")` (`common/exception/ApiException.java`). `ProblemExceptionHandler` renders RFC 9457 problem+json with the `code`. Codes are stable: never rename one that is shipped.
- Atomic Postgres updates are `@Modifying` queries on the `JpaRepository`. A schema change needs a new migration (skill `db-migration`).

## 4. OpenAPI (springdoc, code-first)

- Declare statuses with `@ApiResponse(responseCode = "404")`, parameters with `@Parameter`, field facts with `@Schema`. Do not restate status codes, error codes, headers, required fields or types in a description. Add a description only for something a caller cannot read from the spec.
- User-facing text (summaries, descriptions, error titles/details, validation messages) says what the endpoint does, what to send, or what went wrong. No internals (storage, frameworks, tables, races, design reasons).

## 5. Comments

Per `AGENTS.md`: a complete Javadoc (what/why, `@param` for every parameter, `@return` when not obvious, `@throws` for important `ApiException`s) or nothing. No `//` above methods. Trivial records and obvious controller methods get none. Tabs (4 Java), braces always, full names.

## 6. Tests

Tests mirror the main packages under `backend/src/test/java/cc/fascinated/prism/`. Extend `support/IntegrationTestBase` (Testcontainers) and use the helpers in `support/` (`AccountFixtures`, `BrowserClient`, `EventFixtures`). Model on `tenancy/project/controller/ProjectEndpointTests.java`. Cover success, validation failure, the `code` of each error, and access from a non-member (must be 404/403, never another project's data).

## 7. Regenerate the spec

```
flock $TMPDIR/gradle.lock ./gradlew exportOpenApi   # from backend/
```
This runs `OpenApiSpecTests` and writes `backend/openapi.json`. Commit it with the change: the build fails if it is stale. Never hand-edit it.

## 8. Consumers

- Frontend (`frontend/`, bun): `bun run generate:api` rewrites `frontend/src/api/schema.d.ts` from `backend/openapi.json`. Add or update the query in `frontend/src/lib/queries/<area>.ts` (uses `api` from `src/lib/http/api.ts` and `requireData`), map responses in `src/lib/project/entities.ts`, and add any new key to `src/lib/queries/keys.ts` (keys nest, so mutations invalidate the parent key). Then `bun run typecheck`, `bun run lint`, `bun test src`.
- Clients (`clients/`): the Java client (`clients/java`) is generated from `backend/openapi.json` but keeps only the ingest endpoint and its schemas (`filterIngestSpec` in `build.gradle.kts`). The TypeScript client (`clients/typescript/src`) is hand-written. Touch them only when the ingest API or its DTOs change: update the wire types (`wire.ts`, `limits.ts`) and `examples/` if affected, then `bun test` in `clients/typescript`.

If an MCP tool wraps the endpoint, or the change touches scopes, limits or error codes, follow skill `mcp-sync` too.

## 9. Verify

Start the dev stack (`docker/compose.dev.yml`, never `down -v`), then run from `backend/` in the background and wait for the completion notice:

```
flock $TMPDIR/gradle.lock ./gradlew build
```
Use the Bash tool's `run_in_background`. Do not poll with `pgrep -f`. Do not commit unless asked (`type(app): lowercase summary`).
