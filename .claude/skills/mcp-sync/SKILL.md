---
name: mcp-sync
description: Use when a change affects what Prism's MCP server exposes or teaches, i.e. the dashboard definition, panel types, aggregations, query model or display formats, ingest or the clients' public API, registry/discovery (event names, properties, metrics, labels), an API endpoint an MCP tool wraps, access-token scopes, limits, caps or error codes, or built-in dashboards. Covers the tools, guide topics, resources, prompts, server instructions, docs, eval prompts and tests to update.
---

# Keeping the MCP server in step

The MCP server (`backend/src/main/java/cc/fascinated/prism/platform/mcp/`) is how models build dashboards, and the guide is what they learn from. A feature that changes without it leaves models writing invalid or outdated dashboards. Read `AGENTS.md` first.

## When to use

Any change to:
- the dashboard definition, panel types, aggregations, query model or display formats (also see skill `dashboard-definition`)
- ingest or the clients' public API (event shape, limits)
- registry/discovery: event names, properties, metrics, labels
- an endpoint or service an MCP tool wraps (also see skill `api-endpoint`)
- access-token scopes (`AccessTokenScope`) or the token service
- limits, caps (`QueryProperties`, `RegistryProperties`) or error codes
- built-in dashboards (`backend/src/main/resources/dashboards/*.json`)

## Layout (`platform/mcp/`)

- `tool/`: one `@Component` per tool, e.g. `CreateDashboardTool`. A method carries `@McpTool(name, description)`, `@RequiresScope(AccessTokenScope.X)` and takes `McpTransportContext context` first. Parameters use `@McpToolParam(description, required)`. Spring AI registers it from the annotation; there is no list to edit.
- `resource/DashboardResources`: `prism://guide/{topic}` and `prism://schema/dashboard`.
- `prompt/DashboardPrompts`: `@McpPrompt` methods (`build_dashboard`, `review_dashboard`).
- `guide/`: `DashboardGuide` (renders topics), `GuideTopic` (enum of topics), `GuidePlaceholders` (values for `{{name}}`).
- `preview/`: `PanelPreviewer` (`preview_panel`) and `PreviewHints` (hints when a preview is empty or wrong).
- `write/McpDashboardWriter`, `support/` (`McpProblems`, `McpToolError`, `McpPaging`, `McpArguments`), `dto/`, `config/McpConfiguration`.
- Server instructions: `spring.ai.mcp.server.instructions` in `backend/src/main/resources/application.yml`.
- Guide text: `backend/src/main/resources/mcp/guide/<topic>.md`.

## Checklist

1. **Tools** (`tool/`): add, rename or retire tools. Every tool, resource and prompt method MUST declare `@RequiresScope`; `McpToolVisibility` throws at startup otherwise, and `McpScopeEnforcement` checks the scope on every call. A new scope goes in `AccessTokenScope` (`identity/token/model/`), the token UI and `docs/mcp.md`.
2. **Descriptions and parameters**: the `description` is what the model reads. Keep it short, say what to send and what comes back. Parameter names are camelCase (`dryRun`, `expectedVersion`); `DashboardGuideTests.toolTextNamesParametersLikeTheRealToolsDo` fails when text names a parameter that does not exist.
3. **Errors**: tools throw `ApiException` with a stable `code`; `McpScopeEnforcement` turns it into `McpToolError`. Never rename a shipped code, and mention new ones in the tool description when the model must react. Validator problems get a guide hint through `McpProblems` and `GuideTopic.forPath`: a new definition area needs a branch there.
4. **Server instructions** (`application.yml`): update when the working order, a rule or a tool name it mentions changes. `serverInstructionsStayUnderTheirSizeCap` caps its size.
5. **Guide** (`mcp/guide/*.md`): update every topic that describes the changed behaviour (queries, aggregations, panel-types, display-and-formats, filters-and-variables, layout, recipes, pitfalls, examples). To add a topic: create `mcp/guide/<id>.md`, add a `GuideTopic` constant (id plus one-line summary, which the index and `get_dashboard_guide` list; resources read it through `DashboardGuide.read`), and extend `GuideTopic.forPath` if validator paths should point to it. Topics are loaded at startup, so a missing file or unknown placeholder stops the app.
6. **Resources and prompts**: the guide resource needs no edit for a new topic (it takes any id). Update `DashboardPrompts` when the recommended workflow changes, and the schema resource follows `definition.schema.json` automatically.
7. **`preview_panel`, `validate_dashboard`**: when the query model or a panel type changes, check `PanelPreviewer` and `PreviewHints` (unknown event or property hints) still match, and extend them for new discovery concepts.
8. **Docs**: `docs/mcp.md` (scopes table, "What it can do", prompts, resources).
9. **Eval**: `mcp-eval/prompts.ts` gets a prompt for a new capability. Run `mcp-eval/eval.ts` (see `mcp-eval/README.md`; needs a stack with events, an API key and a dev project) after guide, description or instruction changes. It is not in CI.
10. **Tests** (`backend/src/test/java/cc/fascinated/prism/platform/mcp/`): `tool/McpReadToolsTests`, `tool/McpWriteToolsTests`, `tool/McpResourcesAndPromptsTests`, `auth/McpEndpointTests`, `support/McpToolScopeTests`, `guide/DashboardGuideTests`, `preview/`. Add a case per new tool, parameter, error code and scope; a read-only token must not see write tools.

## Guide text comes from code

Never hard-code a limit, id, enum value or count in the markdown. Write `{{name}}` and let `GuidePlaceholders.build` supply it from the code or the live schema (`schemaList(schema, "/json/pointer")` for schema enums, `list(Enum.values(), ...)` for enums, `QueryProperties` for limits). To expose a new value: add a `values.put("name", ...)` line there, then use `{{name}}` in the topic. Rendering happens once at startup, so an unknown placeholder fails the application and `everyTopicRendersWithoutPlaceholdersLeft` fails the test. Examples are fenced as ` ```json panel ` or ` ```json dashboard `; `everyTaggedExampleIsAValidDashboard` runs each through the real validator, so a stale example fails the build. Keep examples minimal and current.

## Verify

From `backend/`, following skill `run-gradle` (behind the lock, in the background, log to `$TMPDIR`):

```
flock $TMPDIR/gradle.lock ./gradlew test --tests 'cc.fascinated.prism.platform.mcp.*' > $TMPDIR/gradle-mcp.log 2>&1
flock $TMPDIR/gradle.lock ./gradlew build > $TMPDIR/gradle-build.log 2>&1
```

- `DashboardGuideTests` passes (examples valid, placeholders resolve, every enum value and aggregation appears in the guide).
- The app starts: `McpToolVisibility` and `McpScopeEnforcement` fail the context if a tool lacks `@RequiresScope`, and the guide renders at startup (`McpEndpointTests` boots it).
- If cheap, with the dev stack running, call the endpoint (`/api/mcp`, header `Authorization: Bearer prm_...`) with an MCP client or `mcp-eval`, and check the tool list, one changed tool and one guide topic.

## Definition of done

- [ ] Tools, descriptions, parameter names (camelCase) and `@RequiresScope` match the feature
- [ ] New or changed error codes are stable and covered by a test
- [ ] Guide topics updated; no hard-coded limits, ids or enums (placeholders only); examples valid
- [ ] New topic registered in `GuideTopic` with a summary
- [ ] Server instructions, prompts, `PreviewHints` and `docs/mcp.md` still true
- [ ] `mcp-eval/prompts.ts` covers a new capability
- [ ] MCP tests added or updated; `./gradlew build` passes
