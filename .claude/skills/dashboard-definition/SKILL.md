---
name: dashboard-definition
description: Use when adding, changing, renaming, retyping or removing a dashboard definition field, panel type or display option in Prism (definition.schema.json, panel `display`, variables, `time`, `refresh`). Covers the schema_version bump, the one-way DashboardMigration step, and every backend and frontend file to touch.
---

# Changing the dashboard definition

The dashboard document is validated against `backend/src/main/resources/dashboard/definition.schema.json` and mirrored by hand in `frontend/src/lib/dashboard/dashboards.ts`. Stored rows keep their `definition_version`; the API accepts only the current `schema_version`.

## Decision table

AGENTS.md rule: **any change to the definition shape bumps `schema_version` and adds a `DashboardMigration` step.** There is no "no bump" case.

| Change | Bump + step? | Step body |
|---|---|---|
| New optional field, panel type or display option | Yes | Empty `apply` (old documents are already valid in the new shape) |
| New required field | Yes | Fill a default in every place it is required |
| Rename a field | Yes | Move the value to the new key |
| Retype / reshape a field | Yes | Convert the value; drop it when it cannot be expressed (document that in the class Javadoc) |
| Remove a field | Yes | `remove` the key (the schema forbids unknown fields) |
| Tighten a semantic check only (validator, no shape change) | No | Add a validator test only |

## Defaults are stored, not assumed

Every stored dashboard is canonical: the validator returns the document with every schema default filled in (`DashboardCanonicaliser` in `dashboard/canonical/`), and every write path stores that output (create, update, restore, MCP dry runs). A new field with a default therefore needs: a `default` in the schema, a line in `DashboardCanonicaliser.fill` (the test `everyFilledValueIsTheDefaultTheSchemaDeclares` keeps the two in step), and a migration step that calls `DashboardCanonicaliser.fill` so old rows get it (do not copy the defaults into the step). The frontend never defaults a missing field (`parseDashboardDefinition` rejects it); the type marks it required.

## Checklist (in order)

1. `definition.schema.json`: change the shape and raise `properties.schema_version.const`.
2. `DashboardDefinitionValidator` (`dashboard/validation/`): add semantic checks the schema cannot express, e.g. in `checkDisplay` or `checkPanels`. Messages name the place (`panels[2].display.y_axis: ...`) and are short, user-facing text.
3. `dashboard/migration/step/`: add `XxxMigration implements DashboardMigration` annotated `@Component` with `fromVersion()` = the old version. Spring collects it into `DashboardMigrator`; no manual registration.
4. `DashboardMigrator.CURRENT_VERSION`: raise by one. The constructor fails at startup unless steps cover `1..CURRENT_VERSION-1` once each.
5. Backend tests (`backend/src/test/java/cc/fascinated/prism/analytics/dashboard/`):
   - `migration/DashboardMigratorTests`: construct `new DashboardMigrator(List.of(new ColumnFormatMigration(), new YourMigration()))`, add a test for the step. Update version literals in existing tests (`migrate(document, 1)` expectations, `schema_version` assertions, `rejectsUnknownVersions`).
   - `validation/DashboardDefinitionValidatorTests`: valid and invalid cases via `assertInvalid(json, "panels[0]")`; fixtures declare the current `schema_version`.
   - `migration/DashboardUpgradeRunnerTests` and `controller/DashboardEndpointTests` if they hard-code versions.
6. Frontend `frontend/src/lib/dashboard/dashboards.ts`: raise `DASHBOARD_SCHEMA_VERSION`, update `DashboardDefinition`, `PanelDisplay` and panel types by hand (they are not generated from the schema); keep `starterDefinition` valid.
7. Frontend editing: `lib/panels/panel-form.ts` (form constants/helpers), `lib/dashboard/dashboard-draft.ts` (`PanelChanges`, `draftReducer` when the field is edited), `lib/panels/display.ts` (`pruneDisplay` must drop empty/default values so they are not saved), editor UI in `components/panel-editor/panel-editor-sheet.tsx` plus the field components (`display-fields.tsx`, `table-fields.tsx`, `format-fields.tsx`, `axis-fields.tsx`, `threshold-fields.tsx`).
8. Frontend rendering: `components/panels/dashboard-panel.tsx`, `query-panel.tsx`, `components/panels/time-series-chart.tsx`, `components/panels/panel-table.tsx`, whichever consume the field. New panel types also need `panelTypeLabels`, `panelMinSizes` (`lib/dashboard/dashboards.ts`) and `components/panel-editor/panel-type-picker.tsx`.
9. Frontend tests next to the lib files (`panel-form.test.ts`, `dashboard-draft.test.ts`, `display.test.ts`).
10. `examples/minecraft-server/dashboard.json` and the code-defined dashboards `backend/src/main/resources/dashboards/project-overview.json` and `prism-metrics.json`: update to the new `schema_version` and shape by hand (they are never migrated; `DashboardDefinitionValidatorTests.shippedDashboardsAreValidAtTheCurrentVersion` fails if one is left behind).
11. Only if DTOs or endpoints changed: `./gradlew exportOpenApi` (regenerates `backend/openapi.json`), then in `frontend/` `bun run generate:api`. The definition itself is an opaque JSON node in the DTOs, so a shape change alone does not need this.

## Worked example: the real step

`ColumnFormatMigration` (v1 to v2) replaced a column's `scale`/`unit` with `format`:

```java
/**
 * Version 1 to 2: a table column's {@code scale} and {@code unit} are replaced by {@code format}.
 * <p>
 * A scale cannot be expressed as a format, so a column with a {@code scale} other than 1 loses both fields and shows
 * the raw value. A column that already has a {@code format} keeps it.
 */
@Component
public class ColumnFormatMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 1;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode panel : document.path("panels")) {
			for (JsonNode column : panel.path("display").path("columns")) {
				if (column instanceof ObjectNode columnObject) {
					migrateColumn(columnObject);
				}
			}
		}
	}
	// migrateColumn removes scale/unit and puts format; see the real class
}
```

Its test builds a version-1 document, calls `migrator.migrate(document, 1)` and asserts the shape and `schema_version`.

## Worked example: rename field X to Y

Say v2 to v3 renames `display.legend` to `display.legend_position`:

```java
/**
 * Version 2 to 3: {@code display.legend} is renamed to {@code display.legend_position}.
 */
@Component
public class LegendPositionMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 2;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode panel : document.path("panels")) {
			if (panel.path("display") instanceof ObjectNode display && display.has("legend")) {
				display.set("legend_position", display.remove("legend"));
			}
		}
	}
}
```

Test, in `DashboardMigratorTests` (migrator built with all steps, `CURRENT_VERSION = 3`):

```java
@Test
void legendIsRenamedToLegendPosition() {
	ObjectNode document = (ObjectNode) mapper.readTree("{\"schema_version\":2,\"time\":{\"from\":\"now-1h\","
		+ "\"to\":\"now\"},\"panels\":[{\"id\":\"p1\",\"display\":{\"legend\":\"right\"}}]}");

	migrator.migrate(document, 2);

	assertThat(document.path("panels").get(0).path("display").toString()).isEqualTo("{\"legend_position\":\"right\"}");
	assertThat(document.path("schema_version").asInt()).isEqualTo(3);
}
```

Also: schema const to 3, `CURRENT_VERSION = 3`, `DASHBOARD_SCHEMA_VERSION = 3`, rename in the schema/types/form/renderer/example.

The MCP guide and tools teach this shape to models, so follow skill `mcp-sync` for every definition change (guide topics, placeholders, prompts, docs).

## Pitfalls

- Steps are pure and one-way: edit only the given `ObjectNode`, no I/O, no clock, no reverse step.
- Never set `schema_version` inside a step; `DashboardMigrator.migrate` sets it after each step.
- Never edit an existing step to follow a later shape change; add a new one.
- No dual reading: the validator, schema and frontend understand only the current shape. Do not accept both old and new keys.
- The API never migrates input; an older or newer `schema_version` is `400 invalid_dashboard` ("schema_version: must be N"). Old exports and example files must be updated by hand.
- `DashboardUpgradeRunner` rewrites every outdated row at backend startup (after Flyway, before the web server), in one transaction per row, and bumps the row `version` like a save, so open editors get `409 version_conflict`. The dev database upgrades on the next backend start; no volume reset needed.
- A missing or duplicated step fails startup (`DashboardMigrator` constructor), and the unit test `aMissingStepFailsConstruction` covers it.
- Postgres `definition_version` is a data value, not a Flyway change; no SQL migration is needed.
- Code comments follow AGENTS.md: complete Javadoc or nothing, no `//` lines above methods, tabs for indentation, full names.

## Verify

Run from the repo root (long commands in the background, never poll with `pgrep -f`):

```
cd backend && ./gradlew test        # run_in_background; Testcontainers, needs docker
cd frontend && bunx tsc --noEmit
cd frontend && bun test
cd frontend && bun run build
```

Before calling it done, run `./gradlew build` in the background (also checks `openapi.json` is fresh).

## Done checklist

- [ ] Schema shape changed and `schema_version` const raised
- [ ] `CURRENT_VERSION` and `DASHBOARD_SCHEMA_VERSION` equal the schema const
- [ ] New `@Component` step with `fromVersion()` = old version, plus a test
- [ ] Validator checks and tests for the new rules
- [ ] Frontend types, form, draft, `pruneDisplay`, editor UI and renderer updated
- [ ] `examples/minecraft-server/dashboard.json` and `starterDefinition` valid at the new version
- [ ] MCP server in step (skill `mcp-sync`)
- [ ] Guide examples under `backend/src/main/resources/mcp/guide/` still validate (`DashboardGuideTests`) and the guide text matches the new shape
- [ ] OpenAPI regenerated only if DTOs changed
- [ ] Backend tests, `tsc`, `bun test` and `bun run build` pass
