import { describe, expect, test } from "bun:test"
import { maxVariables } from "@/lib/dashboard/dashboard-settings"
import {
	DASHBOARD_SCHEMA_VERSION,
	defaultMaxSlices,
	legendPositions,
	maxMaxSlices,
	minMaxSlices,
	panelTypes,
	pieValueLabels,
	refreshOptionLabels,
	statReductions,
} from "@/lib/dashboard/dashboards"
import { maxDecimals } from "@/lib/format/formats"
import {
	maxFilters,
	maxGroupBy,
	maxMetrics,
	maxMetricKeyLength,
	maxValueLabels,
	metricKeyPattern,
} from "@/lib/panels/panel-form"
import { keyPattern } from "@/lib/panels/property-keys"
import { maxThresholds, thresholdColors } from "@/lib/panels/thresholds"

const schema = await Bun.file(
	new URL(
		"../../../../backend/src/main/resources/dashboard/definition.schema.json",
		import.meta.url
	)
).json()

const definitions = schema.$defs
const panelProperties = schema.properties.panels.items.properties
const queryProperties = definitions.query.properties
const displayProperties = definitions.display.properties

const sortedItems = (items: readonly string[]) => [...items].sort()

describe("definition schema", () => {
	test("schema version", () => {
		expect(DASHBOARD_SCHEMA_VERSION).toBe(
			schema.properties.schema_version.const
		)
	})

	test.each([
		["panel types", [...panelTypes, "row"], panelProperties.type.enum],
		["legend positions", legendPositions, displayProperties.legend.enum],
		["pie value labels", pieValueLabels, displayProperties.show_values.enum],
		["stat reductions", statReductions, displayProperties.reduce.enum],
		[
			"refresh options",
			Object.keys(refreshOptionLabels),
			schema.properties.refresh.enum,
		],
		[
			"threshold colors",
			thresholdColors,
			definitions.thresholds.items.properties.color.enum,
		],
	])(
		"the editor's %s match the schema enum",
		(_name, editorValues, schemaValues) => {
			expect(sortedItems(editorValues)).toEqual(sortedItems(schemaValues))
		}
	)

	test("editor limits and patterns match the schema", () => {
		expect(defaultMaxSlices).toBe(displayProperties.max_slices.default)
		expect(minMaxSlices).toBe(displayProperties.max_slices.minimum)
		expect(maxMaxSlices).toBe(displayProperties.max_slices.maximum)
		expect(keyPattern.source).toBe(definitions.identifier.pattern)
		expect(metricKeyPattern.source).toBe(
			queryProperties.metrics.items.properties.key.pattern
		)
		expect(maxMetricKeyLength).toBe(
			queryProperties.metrics.items.properties.key.maxLength
		)
		expect(maxFilters).toBe(definitions.filters.maxItems)
		expect(maxGroupBy).toBe(queryProperties.group_by.maxItems)
		expect(maxMetrics).toBe(queryProperties.metrics.maxItems)
		expect(maxThresholds).toBe(definitions.thresholds.maxItems)
		expect(maxVariables).toBe(schema.properties.variables.maxItems)
		expect(maxValueLabels).toBe(displayProperties.value_labels.maxProperties)
		expect(maxDecimals).toBe(definitions.decimals.maximum)
	})
})
