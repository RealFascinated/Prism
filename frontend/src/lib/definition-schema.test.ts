import { describe, expect, test } from "bun:test"
import { maxVariables } from "./dashboard-settings"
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
} from "./dashboards"
import { maxDecimals } from "./formats"
import {
	maxFilters,
	maxGroupBy,
	maxMetrics,
	maxMetricKeyLength,
	maxValueLabels,
	metricKeyPattern,
} from "./panel-form"
import { keyPattern } from "./property-keys"
import { maxThresholds, thresholdColors } from "./thresholds"

const schema = await Bun.file(
	new URL(
		"../../../backend/src/main/resources/dashboard/definition.schema.json",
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

	test("actor kind is declared on queries and actor id variables", () => {
		expect(queryProperties.actor_kind).toBeDefined()
		expect(
			schema.properties.variables.items.properties.actor_kind
		).toBeDefined()
	})

	test("panel types", () => {
		expect(sortedItems([...panelTypes, "row"])).toEqual(
			sortedItems(panelProperties.type.enum)
		)
	})

	test("legend positions", () => {
		expect(sortedItems(legendPositions)).toEqual(
			sortedItems(displayProperties.legend.enum)
		)
	})

	test("pie value labels", () => {
		expect(sortedItems(pieValueLabels)).toEqual(
			sortedItems(displayProperties.show_values.enum)
		)
	})

	test("stat reductions", () => {
		expect(sortedItems(statReductions)).toEqual(
			sortedItems(displayProperties.reduce.enum)
		)
	})

	test("refresh options", () => {
		expect(sortedItems(Object.keys(refreshOptionLabels))).toEqual(
			sortedItems(schema.properties.refresh.enum)
		)
	})

	test("threshold colors", () => {
		expect(sortedItems(thresholdColors)).toEqual(
			sortedItems(definitions.thresholds.items.properties.color.enum)
		)
	})

	test("pie slice limits", () => {
		expect(defaultMaxSlices).toBe(displayProperties.max_slices.default)
		expect(minMaxSlices).toBe(displayProperties.max_slices.minimum)
		expect(maxMaxSlices).toBe(displayProperties.max_slices.maximum)
	})

	test("panel and column field names", () => {
		expect(keyPattern.source).toBe(definitions.identifier.pattern)
	})

	test("column keys", () => {
		expect(metricKeyPattern.source).toBe(
			queryProperties.metrics.items.properties.key.pattern
		)
		expect(maxMetricKeyLength).toBe(
			queryProperties.metrics.items.properties.key.maxLength
		)
	})

	test("editor limits", () => {
		expect(maxFilters).toBe(definitions.filters.maxItems)
		expect(maxGroupBy).toBe(queryProperties.group_by.maxItems)
		expect(maxMetrics).toBe(queryProperties.metrics.maxItems)
		expect(maxThresholds).toBe(definitions.thresholds.maxItems)
		expect(maxVariables).toBe(schema.properties.variables.maxItems)
		expect(maxValueLabels).toBe(displayProperties.value_labels.maxProperties)
		expect(maxDecimals).toBe(definitions.decimals.maximum)
	})
})
