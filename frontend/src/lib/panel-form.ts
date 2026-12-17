import { z } from "zod"
import {
	acceptsProperty,
	type Aggregation,
	aggregationLabels,
	aggregations,
	isTableOnly,
	requiresProperty,
} from "./aggregations"
import {
	type ActorMeasure,
	actorIntervals,
	actorMeasureIds,
	actorMeasureLabels,
	defaultActorMeasure,
	isActorMeasure,
	maxHorizonDays,
	minHorizonDays,
	singleActorFamily,
} from "./actor-measures"
import {
	allEventsFilter,
	type ColumnDisplay,
	colorScales,
	defaultColorScale,
	isAllEventsFilter,
	type DataPanel,
	defaultStatReduction,
	maxMaxSlices,
	minMaxSlices,
	type PanelDisplay,
	panelTypes,
	defaultLegend,
	hasLegend,
	legendPositions,
	pieValueLabels,
	type StatReduction,
	statReductions,
} from "./dashboards"
import { queryReadsActorId, variableNameIn } from "./dashboard-variables"
import { pruneDisplay } from "./display"
import { builtInFields, keyPattern, maxKeyLength } from "./property-keys"
import { formatIds, maxDecimals } from "./formats"
import {
	defaultMetricAggregation,
	type MetricKind,
	metricAggregationsFor,
} from "./metrics"
import { statReduceProblem } from "./stat"
import { singleValueKey } from "./table-data"
import {
	maxThresholds,
	thresholdColors,
	thresholdOperators,
	type Threshold,
} from "./thresholds"

export const maxFilters = 10
export const maxGroupBy = 3
const maxInValues = 100
export const maxMetrics = 8
export const maxRowLimit = 50
export const maxValueLabels = 100
export const colorScaleLabels: Record<(typeof colorScales)[number], string> = {
	blue: "Blue",
	green: "Green",
	orange: "Orange",
	red: "Red",
	purple: "Purple",
	gray: "Gray",
}

export const minValueBuckets = 2
/** Matches the backend's default `max-value-buckets`. */
export const maxValueBuckets = 100
export const defaultValueBuckets = 40

/** Where a panel's numbers come from. */
export const panelSources = ["events", "metrics", "actors"] as const
export type PanelSource = (typeof panelSources)[number]

export const panelSourceLabels: Record<PanelSource, string> = {
	events: "Events",
	metrics: "Metrics",
	actors: "Actors",
}

/** Every name an aggregation field may hold: the event and metric aggregations plus the actor measures. */
export type Measure = Aggregation | ActorMeasure
const measureIds = [...aggregations, ...actorMeasureIds] as [
	Measure,
	...Measure[],
]

/** The label of an event, metric or actor measure. */
export function measureLabel(measure: Measure): string {
	return isActorMeasure(measure)
		? actorMeasureLabels[measure]
		: aggregationLabels[measure]
}

/**
 * Choice in the acquisition group field: every actor, the actors without a value for the dimension, or the actors
 * whose value is typed in `acquisitionValue`. Kept apart from the saved `acquisition_value` object, which needs a
 * present flag.
 */
export const acquisitionGroups = ["all", "none", "value"] as const
export type AcquisitionGroup = (typeof acquisitionGroups)[number]

const metricNamePattern = /^[A-Za-z_][A-Za-z0-9_.]*$/

const filterOperators = [
	"eq",
	"neq",
	"in",
	"contains",
	"starts_with",
	"ends_with",
	"gt",
	"lt",
] as const

export const operatorLabels: Record<FilterOperator, string> = {
	eq: "is",
	neq: "is not",
	in: "is one of",
	contains: "contains",
	starts_with: "starts with",
	ends_with: "ends with",
	gt: "is greater than",
	lt: "is less than",
}

export const intervals = [
	"auto",
	"1s",
	"2s",
	"5s",
	"10s",
	"15s",
	"30s",
	"1m",
	"2m",
	"5m",
	"10m",
	"15m",
	"30m",
	"1h",
	"2h",
	"3h",
	"6h",
	"12h",
	"1d",
] as const

export const intervalLabels: Record<Interval, string> = {
	auto: "Automatic",
	"1s": "1 second",
	"2s": "2 seconds",
	"5s": "5 seconds",
	"10s": "10 seconds",
	"15s": "15 seconds",
	"30s": "30 seconds",
	"1m": "1 minute",
	"2m": "2 minutes",
	"5m": "5 minutes",
	"10m": "10 minutes",
	"15m": "15 minutes",
	"30m": "30 minutes",
	"1h": "1 hour",
	"2h": "2 hours",
	"3h": "3 hours",
	"6h": "6 hours",
	"12h": "12 hours",
	"1d": "1 day",
}

const ratePers = ["1s", "1m", "1h", "1d"] as const

export const ratePerLabels: Record<RatePer, string> = {
	"1s": "per second",
	"1m": "per minute",
	"1h": "per hour",
	"1d": "per day",
}

const defaultRatePer: RatePer = "1m"

/** A minimum interval is any fixed interval, or none. */
type MinIntervalChoice = "none" | Exclude<Interval, "auto">

const minIntervalChoices = [
	"none",
	...intervals.filter((interval) => interval !== "auto"),
] as [MinIntervalChoice, ...MinIntervalChoice[]]

export const minIntervalLabels: Record<MinIntervalChoice, string> = {
	none: "None",
	...(Object.fromEntries(
		Object.entries(intervalLabels).filter(([interval]) => interval !== "auto")
	) as Record<Exclude<Interval, "auto">, string>),
}

type RatePer = (typeof ratePers)[number]
type FilterOperator = (typeof filterOperators)[number]
export type Interval = (typeof intervals)[number]

const fieldSchema = z
	.string()
	.trim()
	.min(1, "Choose a property.")
	.max(maxKeyLength, `Use at most ${maxKeyLength} characters.`)
	.refine(
		(value) =>
			(builtInFields as readonly string[]).includes(value) ||
			keyPattern.test(value),
		"Use letters, digits and underscores, not starting with a digit."
	)

const filterSchema = z
	.object({
		property: fieldSchema,
		op: z.enum(filterOperators),
		value: z.string().max(1000, "Use at most 1000 characters."),
	})
	.superRefine((filter, context) => {
		const value = filter.value.trim()
		const isVariable = variableNameIn(value) !== null
		if (filter.op === "gt" || filter.op === "lt") {
			if (!isVariable && (value === "" || Number.isNaN(Number(value)))) {
				context.addIssue({
					code: "custom",
					path: ["value"],
					message: "Enter a number.",
				})
			}
			if (filter.property === "event_name") {
				context.addIssue({
					code: "custom",
					path: ["property"],
					message: "Choose a property that holds numbers.",
				})
			}
		} else if (filter.op === "in" && !isVariable) {
			const count = splitList(value).length
			if (count === 0) {
				context.addIssue({
					code: "custom",
					path: ["value"],
					message: "Enter at least one value.",
				})
			} else if (count > maxInValues) {
				context.addIssue({
					code: "custom",
					path: ["value"],
					message: `Use at most ${maxInValues} values.`,
				})
			}
		}
	})

export const metricKeyPattern = /^[a-z][a-z0-9_]*$/

const thresholdSchema = z.object({
	op: z.enum(thresholdOperators),
	value: z
		.string()
		.trim()
		.refine(
			(value) => value !== "" && Number.isFinite(Number(value)),
			"Enter a number."
		),
	color: z.enum(thresholdColors),
})

const thresholdsSchema = z
	.array(thresholdSchema)
	.max(maxThresholds, `Use at most ${maxThresholds} colour rules.`)

/** `default` leaves the format out of the saved panel. */
export const defaultFormatChoice = "default"
const formatChoiceSchema = z.enum([defaultFormatChoice, ...formatIds])
export type FormatChoice = z.infer<typeof formatChoiceSchema>

const decimalsPattern = new RegExp(`^([0-9]|${maxDecimals})$`)
const decimalsMessage = `Use a whole number from 0 to ${maxDecimals}.`

const metricSchema = z.object({
	key: z.string(),
	label: z.string().trim().max(64, "Use at most 64 characters."),
	aggregation: z.enum(measureIds),
	property: z.string().trim(),
	per: z.enum(ratePers),
	format: formatChoiceSchema,
	decimals: z.string().trim(),
	thresholds: thresholdsSchema,
})

export const statReductionLabels: Record<StatReduction, string> = {
	last: "Last",
	first: "First",
	sum: "Total",
	avg: "Average",
	min: "Min",
	max: "Max",
}

const valueFormats = ["none", "humanize"] as const

export const valueFormatLabels: Record<(typeof valueFormats)[number], string> =
	{
		none: "As sent",
		humanize: "Readable text",
	}

export const legendLabels: Record<(typeof legendPositions)[number], string> = {
	top: "Above",
	bottom: "Below",
	right: "Right",
	hidden: "Hidden",
}

/** `none` leaves the slice labels out of the saved panel. */
const noSliceLabels = "none"
const sliceLabelChoices = [noSliceLabels, ...pieValueLabels] as const

export const sliceLabelLabels: Record<
	(typeof sliceLabelChoices)[number],
	string
> = {
	none: "None",
	value: "Value",
	percent: "Percent",
	both: "Value and percent",
}

const orderDirections = ["desc", "asc"] as const

export const orderDirectionLabels: Record<
	(typeof orderDirections)[number],
	string
> = { desc: "Highest first", asc: "Lowest first" }

export const panelFormSchema = z
	.object({
		title: z
			.string()
			.trim()
			.min(1, "Enter a title.")
			.max(100, "Use at most 100 characters."),
		description: z.string().trim().max(300, "Use at most 300 characters."),
		type: z.enum(panelTypes),
		source: z.enum(panelSources),
		metric: z.string().trim(),
		eventName: z.string().trim().max(128, "Use at most 128 characters."),
		actorKind: z.string(),
		aggregation: z.enum(measureIds),
		property: z.string().trim(),
		per: z.enum(ratePers),
		stream: z.string().trim(),
		horizonDays: z.string().trim(),
		acquisitionDimension: z.string().trim(),
		acquisitionGroup: z.enum(acquisitionGroups),
		acquisitionValue: z.string().trim(),
		groupBy: z
			.array(fieldSchema)
			.max(maxGroupBy, `Group by at most ${maxGroupBy} properties.`),
		filters: z
			.array(filterSchema)
			.max(maxFilters, `Use at most ${maxFilters} filters.`),
		interval: z.enum(intervals),
		minInterval: z.enum(minIntervalChoices),
		multiSeries: z.boolean(),
		metrics: z
			.array(metricSchema)
			.max(maxMetrics, `Use at most ${maxMetrics} columns.`),
		groupLabels: z.record(
			z.string(),
			z.string().trim().max(64, "Use at most 64 characters.")
		),
		orderBy: z.string(),
		orderDirection: z.enum(orderDirections),
		limit: z.string().trim(),
		cohortEvent: z.string().trim().max(128, "Use at most 128 characters."),
		cohortFilters: z.array(filterSchema),
		thresholds: thresholdsSchema,
		reduce: z.enum(statReductions),
		format: formatChoiceSchema,
		decimals: z.string().trim(),
		yMin: z.string().trim(),
		yMax: z.string().trim(),
		valueFormat: z.enum(valueFormats),
		donut: z.boolean(),
		legend: z.enum(legendPositions),
		smooth: z.boolean(),
		showValues: z.enum(sliceLabelChoices),
		maxSlices: z.string().trim(),
		seriesName: z.string().trim().max(100, "Use at most 100 characters."),
		valueBuckets: z.string().trim(),
		colorScale: z.enum(colorScales),
		valueLabels: z
			.array(
				z.object({
					raw: z
						.string()
						.min(1, "Enter the value.")
						.max(256, "Use at most 256 characters."),
					label: z
						.string()
						.trim()
						.min(1, "Enter the text to show.")
						.max(64, "Use at most 64 characters."),
				})
			)
			.max(maxValueLabels, `Use at most ${maxValueLabels} renamed values.`),
	})
	.superRefine((values, context) => {
		if (formReadsActorId(values) && values.actorKind === "") {
			context.addIssue({
				code: "custom",
				path: ["actorKind"],
				message: "Choose the actor kind.",
			})
		}
		const isMetrics = values.source === "metrics"
		if (isMetrics) {
			validateMetricSource(values, context)
		}
		if (values.source === "actors") {
			validateActorSource(values, context)
		}
		if (usesColumns(values)) {
			const keys = validateColumns(values, context)
			if (values.type === "table") {
				validateOrderAndLimit(values, context, keys)
			}
		}
		if (values.type === "pie") {
			validatePie(values, context)
		}
		if (values.type === "heatmap") {
			validateHeatmap(values, context)
		}
		if (
			(values.type === "timeseries" || values.type === "bar") &&
			!usesColumns(values) &&
			values.aggregation === "share_of_cohort"
		) {
			context.addIssue({
				code: "custom",
				path: ["aggregation"],
				message: "Share of cohort is only available in tables, stats and pies.",
			})
		}
		if (
			!isMetrics &&
			!usesColumns(values) &&
			acceptsProperty(values.aggregation) &&
			values.property !== ""
		) {
			if (
				!keyPattern.test(values.property) ||
				values.property.length > maxKeyLength
			) {
				context.addIssue({
					code: "custom",
					path: ["property"],
					message:
						"Use letters, digits and underscores, not starting with a digit.",
				})
			}
		}
		if (
			!isMetrics &&
			!usesColumns(values) &&
			requiresProperty(values.aggregation) &&
			values.property === ""
		) {
			context.addIssue({
				code: "custom",
				path: ["property"],
				message: "Choose the property to count unique values of.",
			})
		}
		if (values.type === "stat" && values.aggregation !== "share_of_cohort") {
			const problem = statReduceProblem(
				{ aggregation: values.aggregation },
				values.reduce
			)
			if (problem) {
				context.addIssue({ code: "custom", path: ["reduce"], message: problem })
			}
		}
		if (
			(values.type === "timeseries" ||
				values.type === "bar" ||
				values.type === "heatmap") &&
			values.interval !== "auto" &&
			values.minInterval !== "none" &&
			intervals.indexOf(values.interval) < intervals.indexOf(values.minInterval)
		) {
			context.addIssue({
				code: "custom",
				path: ["minInterval"],
				message: "The minimum interval cannot be longer than the interval.",
			})
		}
		validateYAxis(values, context)
		if (values.type !== "table") {
			validateDecimals(values, context)
		}
		if (new Set(values.groupBy).size !== values.groupBy.length) {
			context.addIssue({
				code: "custom",
				path: ["groupBy"],
				message: "Each group-by property can be used once.",
			})
		}
		if (isMetrics) {
			if (values.filters.length > maxFilters) {
				context.addIssue({
					code: "custom",
					path: ["filters"],
					message: `Use at most ${maxFilters} filters.`,
				})
			}
			return
		}
		if (values.filters.length + values.cohortFilters.length > maxFilters) {
			context.addIssue({
				code: "custom",
				path: ["filters"],
				message: `Use at most ${maxFilters} filters, counting the cohort's.`,
			})
		}
		if (values.cohortEvent === "" && values.cohortFilters.length > 0) {
			context.addIssue({
				code: "custom",
				path: ["cohortEvent"],
				message: "Choose the event, or remove the cohort filters.",
			})
		}
		values.cohortFilters.forEach((filter, index) => {
			if (filter.property === "event_name") {
				context.addIssue({
					code: "custom",
					path: ["cohortFilters", index, "property"],
					message: "Choose a property.",
				})
			}
		})
		if (
			values.eventName !== "" &&
			values.filters.some((filter) => filter.property === "event_name")
		) {
			context.addIssue({
				code: "custom",
				path: ["eventName"],
				message: "Clear the event name or remove the event_name filter.",
			})
		}
	})

export type PanelFormValues = z.infer<typeof panelFormSchema>
type MetricFormValues = PanelFormValues["metrics"][number]

/** The metric name and aggregations of a metrics panel; the kind-specific rules need the metric, so the editor offers only fitting ones. */
function validateMetricSource(
	values: PanelFormValues,
	context: z.RefinementCtx
) {
	const supported: readonly Measure[] = metricAggregationsFor(undefined)
	if (values.metric === "") {
		context.addIssue({
			code: "custom",
			path: ["metric"],
			message: "Choose a metric.",
		})
	} else if (!metricNamePattern.test(values.metric)) {
		context.addIssue({
			code: "custom",
			path: ["metric"],
			message:
				"Use letters, digits, underscores and dots, not starting with a digit.",
		})
	}
	if (values.type === "heatmap") {
		return
	}
	if (usesColumns(values)) {
		values.metrics.forEach((column, index) => {
			if (!supported.includes(column.aggregation)) {
				context.addIssue({
					code: "custom",
					path: ["metrics", index, "aggregation"],
					message: "Choose an aggregation that metrics support.",
				})
			}
		})
	} else if (!supported.includes(values.aggregation)) {
		context.addIssue({
			code: "custom",
			path: ["aggregation"],
			message: "Choose an aggregation that metrics support.",
		})
	}
}

/** The measures a panel reads: each column's, or the single aggregation's. */
function measuresOf(values: PanelFormValues): Measure[] {
	return usesColumns(values)
		? values.metrics.map((column) => column.aggregation)
		: [values.aggregation]
}

/**
 * The rules an `actors` panel follows that the backend also enforces: one actor kind, measures of one family, a
 * horizon only for cohort measures, an acquisition group only for cohort measures, and daily buckets only.
 */
function validateActorSource(
	values: PanelFormValues,
	context: z.RefinementCtx
) {
	const issue = (path: (string | number)[], message: string) =>
		context.addIssue({ code: "custom", path, message })
	if (values.actorKind === "") {
		issue(["actorKind"], "Choose the actor kind.")
	}
	if (values.eventName !== "") {
		issue(["eventName"], "Actor panels do not use events.")
	}
	if (values.cohortEvent !== "") {
		issue(["cohortEvent"], "Actor panels do not use cohorts.")
	}
	const measures = measuresOf(values)
	measures.forEach((measure, index) => {
		if (!isActorMeasure(measure)) {
			issue(
				usesColumns(values)
					? ["metrics", index, "aggregation"]
					: ["aggregation"],
				"Choose a measure that actors support."
			)
		}
	})
	if (measures.every(isActorMeasure) && measures.length > 0) {
		if (singleActorFamily(measures) === undefined) {
			issue(
				usesColumns(values) ? ["metrics"] : ["aggregation"],
				"Choose measures from one family: daily, cohort, session or lifecycle."
			)
		}
	}
	const family = singleActorFamily(measures)
	if (family === "cohort") {
		const horizon = Number(values.horizonDays)
		if (
			!Number.isInteger(horizon) ||
			horizon < minHorizonDays ||
			horizon > maxHorizonDays
		) {
			issue(
				["horizonDays"],
				`Enter a whole number of days from ${minHorizonDays} to ${maxHorizonDays}.`
			)
		}
	} else if (values.horizonDays !== "") {
		issue(["horizonDays"], "Horizons apply to cohort measures only.")
	}
	if (family !== "cohort" && values.acquisitionDimension !== "") {
		issue(
			["acquisitionDimension"],
			"Acquisition applies to cohort measures only."
		)
	}
	if (values.acquisitionDimension === "" && values.acquisitionGroup !== "all") {
		issue(["acquisitionDimension"], "Choose the acquisition dimension.")
	}
	if (values.acquisitionGroup === "value" && values.acquisitionValue === "") {
		issue(["acquisitionValue"], "Enter the acquisition value.")
	}
	if (
		values.interval !== "auto" &&
		!(actorIntervals as readonly string[]).includes(values.interval)
	) {
		issue(["interval"], "Actor series are daily: choose Automatic or 1 day.")
	}
}

function validateDecimals(values: PanelFormValues, context: z.RefinementCtx) {
	if (values.decimals !== "" && !decimalsPattern.test(values.decimals)) {
		context.addIssue({
			code: "custom",
			path: ["decimals"],
			message: decimalsMessage,
		})
	}
}

function validateHeatmap(values: PanelFormValues, context: z.RefinementCtx) {
	if (values.source !== "metrics") {
		context.addIssue({
			code: "custom",
			path: ["source"],
			message: "A heatmap shows a metric.",
		})
	}
	const columns = Number(values.valueBuckets)
	if (
		!Number.isInteger(columns) ||
		columns < minValueBuckets ||
		columns > maxValueBuckets
	) {
		context.addIssue({
			code: "custom",
			path: ["valueBuckets"],
			message: `Use a whole number from ${minValueBuckets} to ${maxValueBuckets}.`,
		})
	}
}

function validatePie(values: PanelFormValues, context: z.RefinementCtx) {
	if (values.groupBy.length !== 1) {
		context.addIssue({
			code: "custom",
			path: ["groupBy"],
			message: "Group by exactly one property: each value is a slice.",
		})
	}
	validateOrderAndLimit(
		values,
		context,
		new Set([values.metrics.at(0)?.key ?? singleValueKey])
	)
	const slices = Number(values.maxSlices)
	if (
		values.maxSlices !== "" &&
		(!Number.isInteger(slices) ||
			slices < minMaxSlices ||
			slices > maxMaxSlices)
	) {
		context.addIssue({
			code: "custom",
			path: ["maxSlices"],
			message: `Use a whole number from ${minMaxSlices} to ${maxMaxSlices}.`,
		})
	}
}

function validateYAxis(values: PanelFormValues, context: z.RefinementCtx) {
	const isNumber = (text: string) =>
		text === "" || Number.isFinite(Number(text))
	if (!isNumber(values.yMin)) {
		context.addIssue({
			code: "custom",
			path: ["yMin"],
			message: "Enter a number.",
		})
	}
	if (!isNumber(values.yMax)) {
		context.addIssue({
			code: "custom",
			path: ["yMax"],
			message: "Enter a number.",
		})
	}
	if (
		values.yMin !== "" &&
		values.yMax !== "" &&
		isNumber(values.yMin) &&
		isNumber(values.yMax) &&
		Number(values.yMin) >= Number(values.yMax)
	) {
		context.addIssue({
			code: "custom",
			path: ["yMax"],
			message: "Enter a maximum above the minimum.",
		})
	}
}

export const seriesModeLabels = {
	single: "Single aggregation",
	several: "Several aggregations",
}

/** Whether the panel is a time series drawn from several named aggregations instead of one. */
function isMultiSeries(values: Pick<PanelFormValues, "type" | "multiSeries">) {
	return values.type === "timeseries" && values.multiSeries
}

/** Whether the panel's aggregations are the named `metrics` list: a table's columns or a multi-series time series. */
function usesColumns(values: Pick<PanelFormValues, "type" | "multiSeries">) {
	return values.type === "table" || isMultiSeries(values)
}

/** Checks the named columns or series and returns their keys. */
function validateColumns(values: PanelFormValues, context: z.RefinementCtx) {
	const issue = (path: (string | number)[], message: string) =>
		context.addIssue({ code: "custom", path, message })
	if (values.metrics.length === 0) {
		issue(
			["metrics"],
			isMultiSeries(values)
				? "Add at least one series."
				: "Add at least one column."
		)
	}
	const keys = new Set<string>()
	values.metrics.forEach((metric, index) => {
		if (
			!metricKeyPattern.test(metric.key) ||
			metric.key.length > maxMetricKeyLength ||
			keys.has(metric.key) ||
			values.groupBy.includes(metric.key)
		) {
			issue(
				["metrics", index, "label"],
				"Use a different name for this column."
			)
		}
		keys.add(metric.key)
		if (isMultiSeries(values) && isTableOnly(metric.aggregation)) {
			issue(
				["metrics", index, "aggregation"],
				"Choose an aggregation a time series supports."
			)
		}
		const readsProperty = values.source === "events"
		if (
			readsProperty &&
			metric.property !== "" &&
			acceptsProperty(metric.aggregation)
		) {
			if (
				!keyPattern.test(metric.property) ||
				metric.property.length > maxKeyLength
			) {
				issue(
					["metrics", index, "property"],
					"Use letters, digits and underscores, not starting with a digit."
				)
			}
		}
		if (
			readsProperty &&
			requiresProperty(metric.aggregation) &&
			metric.property === ""
		) {
			issue(["metrics", index, "property"], "Choose a property.")
		}
		if (metric.decimals !== "" && !decimalsPattern.test(metric.decimals)) {
			issue(["metrics", index, "decimals"], decimalsMessage)
		}
	})
	return keys
}

/** Row order and row limit of a whole-range query: `metricKeys` are the columns it can be ordered by. */
function validateOrderAndLimit(
	values: PanelFormValues,
	context: z.RefinementCtx,
	metricKeys: ReadonlySet<string>
) {
	const issue = (path: (string | number)[], message: string) =>
		context.addIssue({ code: "custom", path, message })
	if (
		values.orderBy !== "" &&
		!metricKeys.has(values.orderBy) &&
		!values.groupBy.includes(values.orderBy)
	) {
		issue(["orderBy"], "Choose a column or a group.")
	}
	if (values.limit !== "") {
		const limit = Number(values.limit)
		if (!Number.isInteger(limit) || limit < 1 || limit > maxRowLimit) {
			issue(["limit"], `Use a whole number from 1 to ${maxRowLimit}.`)
		}
	}
}

export const maxMetricKeyLength = 32

/** A column key made from its name: lowercase words joined by underscores, unique among `taken`. */
export function metricKeyFor(label: string, taken: readonly string[]) {
	let base = label
		.toLowerCase()
		.replace(/[^a-z0-9]+/g, "_")
		.replace(/^_+|_+$/g, "")
		.slice(0, maxMetricKeyLength - 4)
		.replace(/_+$/, "")
	if (!/^[a-z]/.test(base)) {
		base = `column_${base}`.replace(/_$/, "")
	}
	let key = base
	for (let suffix = 2; taken.includes(key); suffix++) {
		key = `${base}_${suffix}`
	}
	return key
}

/** A new column named after its aggregation, with a key no other column or group uses. */
export function newMetric(
	aggregation: Measure,
	taken: readonly string[]
): MetricFormValues {
	const label = measureLabel(aggregation)
	return {
		key: metricKeyFor(label, taken),
		label,
		aggregation,
		property: "",
		per: defaultRatePer,
		format: defaultFormatChoice,
		decimals: "",
		thresholds: [],
	}
}

type SourceFields = Pick<PanelFormValues, "source" | "aggregation" | "metrics">

/**
 * Moves aggregations a metric's kind cannot do to the kind's default, for the panel and for every table column.
 *
 * @param kind the kind of the chosen metric, or undefined while it is unknown
 * @return the fixed fields, or null when every aggregation already fits
 */
export function reconcileAggregations(
	values: SourceFields,
	kind: MetricKind | undefined
): Pick<SourceFields, "aggregation" | "metrics"> | null {
	if (values.source !== "metrics") {
		return null
	}
	const allowed: readonly Measure[] = metricAggregationsFor(kind)
	const fallback = defaultMetricAggregation(kind)
	const fit = (aggregation: Measure) =>
		allowed.includes(aggregation) ? aggregation : fallback
	const aggregation = fit(values.aggregation)
	const metrics = values.metrics.map((column) => ({
		...column,
		aggregation: fit(column.aggregation),
	}))
	const changed =
		aggregation !== values.aggregation ||
		metrics.some(
			(column, index) =>
				column.aggregation !== values.metrics[index].aggregation
		)
	return changed ? { aggregation, metrics } : null
}

/**
 * The fields to reset when the panel switches source: event names, properties and aggregations of one source mean
 * nothing for the other.
 */
export function switchSource(
	values: Pick<PanelFormValues, "metrics">,
	source: PanelSource
): Pick<
	PanelFormValues,
	| "source"
	| "metric"
	| "eventName"
	| "aggregation"
	| "property"
	| "groupBy"
	| "filters"
	| "valueLabels"
	| "cohortEvent"
	| "cohortFilters"
	| "metrics"
	| "orderBy"
	| "stream"
	| "horizonDays"
	| "acquisitionDimension"
	| "acquisitionGroup"
	| "acquisitionValue"
> {
	const aggregation: Measure =
		source === "metrics"
			? defaultMetricAggregation(undefined)
			: source === "actors"
				? defaultActorMeasure
				: "count"
	return {
		source,
		metric: "",
		eventName: "",
		aggregation,
		property: "",
		groupBy: [],
		filters: [],
		valueLabels: [],
		cohortEvent: "",
		cohortFilters: [],
		metrics: values.metrics.map((column) => ({
			...column,
			aggregation,
			property: "",
		})),
		orderBy: "",
		stream: "",
		horizonDays: "",
		acquisitionDimension: "",
		acquisitionGroup: "all",
		acquisitionValue: "",
	}
}

type PanelQuery = DataPanel["query"]
type PanelFilter = NonNullable<PanelQuery["filters"]>[number]

function splitList(text: string) {
	return text
		.split(",")
		.map((part) => part.trim())
		.filter((part) => part !== "")
}

function filterValueText(value: unknown): string {
	if (Array.isArray(value)) {
		return value.join(", ")
	}
	return value == null ? "" : String(value)
}

function filterValue(filter: PanelFormValues["filters"][number]): unknown {
	const value = filter.value.trim()
	if (variableNameIn(value) !== null) {
		return value
	}
	if (filter.op === "gt" || filter.op === "lt") {
		return Number(value)
	}
	if (filter.op === "in") {
		return splitList(value)
	}
	return filter.value
}

function filterToText(filter: PanelFilter) {
	return {
		property: filter.property,
		op: filter.op,
		value: filterValueText(filter.value),
	}
}

function thresholdsToForm(
	thresholds: readonly Threshold[] | undefined
): PanelFormValues["thresholds"] {
	return (thresholds ?? []).map((rule) => ({
		op: rule.op,
		value: String(rule.value),
		color: rule.color,
	}))
}

function thresholdsOf(rules: PanelFormValues["thresholds"]): Threshold[] {
	return rules.map((rule) => ({
		op: rule.op,
		value: Number(rule.value),
		color: rule.color,
	}))
}

function metricsToForm(
	query: PanelQuery,
	display: PanelDisplay | undefined
): MetricFormValues[] {
	const stored =
		query.metrics ??
		(query.aggregation
			? [
					{
						key: singleValueKey,
						aggregation: query.aggregation,
						property: query.property,
						per: query.per,
					},
				]
			: [])
	return stored.map((metric) => {
		const column = display?.columns?.[metric.key]
		return {
			key: metric.key,
			label: column?.label ?? "",
			aggregation: metric.aggregation,
			property: metric.property ?? "",
			per: metric.per ?? defaultRatePer,
			format: column?.format ?? defaultFormatChoice,
			decimals: column?.decimals === undefined ? "" : String(column.decimals),
			thresholds: thresholdsToForm(column?.thresholds),
		}
	})
}

/** The editor source a stored query source opens as; usage panels open as events. */
function sourceOf(source: PanelQuery["source"]): PanelSource {
	return source === "metrics" || source === "actors" ? source : "events"
}

/** The acquisition choice a stored `acquisition_value` opens as; no value means every group. */
function acquisitionGroupOf(
	value: PanelQuery["acquisition_value"]
): AcquisitionGroup {
	if (value === undefined) {
		return "all"
	}
	return value.present ? "value" : "none"
}

/** Turns a stored panel into form values; an "all events" panel gets an empty event name. */
export function panelToForm(panel: DataPanel): PanelFormValues {
	const { query, display } = panel
	const metrics = metricsToForm(query, display)
	const firstMetric = metrics.at(0)
	const firstAggregation = query.aggregation ?? firstMetric?.aggregation
	return {
		title: panel.title,
		description: panel.description ?? "",
		type: panel.type,
		source: sourceOf(query.source),
		stream: query.stream ?? "",
		horizonDays:
			query.horizon_days?.[0] === undefined
				? ""
				: String(query.horizon_days[0]),
		acquisitionDimension: query.acquisition_dimension ?? "",
		acquisitionGroup: acquisitionGroupOf(query.acquisition_value),
		acquisitionValue: query.acquisition_value?.value ?? "",
		metric: query.metric ?? "",
		eventName: query.event_name ?? "",
		actorKind: query.actor_kind ?? "",
		aggregation: firstAggregation ?? "count",
		property: query.property ?? firstMetric?.property ?? "",
		per: query.per ?? firstMetric?.per ?? defaultRatePer,
		groupBy: query.group_by ?? [],
		filters: (query.filters ?? [])
			.filter(
				(filter) =>
					query.event_name ||
					query.source === "metrics" ||
					query.source === "actors" ||
					!isAllEventsFilter(filter)
			)
			.map(filterToText),
		interval: query.interval ?? "auto",
		minInterval:
			query.min_interval && query.min_interval !== "auto"
				? query.min_interval
				: "none",
		multiSeries: panel.type === "timeseries" && query.metrics !== undefined,
		metrics,
		groupLabels: Object.fromEntries(
			(query.group_by ?? []).flatMap((key) => {
				const label = display?.columns?.[key]?.label
				return label === undefined ? [] : [[key, label]]
			})
		),
		orderBy: query.order_by?.by ?? "",
		orderDirection: query.order_by?.direction ?? "desc",
		limit: query.limit === undefined ? "" : String(query.limit),
		cohortEvent: query.cohort?.event_name ?? "",
		cohortFilters: (query.cohort?.filters ?? []).map(filterToText),
		thresholds: thresholdsToForm(display?.thresholds),
		reduce: display?.reduce ?? defaultStatReduction,
		format: display?.format ?? defaultFormatChoice,
		decimals: display?.decimals === undefined ? "" : String(display.decimals),
		yMin: display?.y_axis?.min === undefined ? "" : String(display.y_axis.min),
		yMax: display?.y_axis?.max === undefined ? "" : String(display.y_axis.max),
		valueFormat: display?.value_format ?? "none",
		donut: display?.donut ?? true,
		legend: display?.legend ?? defaultLegend(panel.type),
		smooth: display?.smooth ?? false,
		showValues: display?.show_values ?? noSliceLabels,
		maxSlices:
			display?.max_slices === undefined ? "" : String(display.max_slices),
		seriesName: display?.series_name ?? "",
		valueBuckets: String(query.value_buckets ?? defaultValueBuckets),
		colorScale: display?.color_scale ?? defaultColorScale,
		valueLabels: Object.entries(display?.value_labels ?? {}).map(
			([raw, label]) => ({ raw, label })
		),
	}
}

function toPanelFilter(
	filter: PanelFormValues["filters"][number]
): PanelFilter {
	return {
		property: filter.property,
		op: filter.op,
		value: filterValue(filter),
	}
}

function columnDisplayOf(
	values: Pick<MetricFormValues, "label" | "format" | "decimals" | "thresholds">
): ColumnDisplay {
	return {
		...(values.label !== "" ? { label: values.label } : {}),
		...(values.format !== defaultFormatChoice ? { format: values.format } : {}),
		...(values.decimals !== "" ? { decimals: Number(values.decimals) } : {}),
		...(values.thresholds.length > 0
			? { thresholds: thresholdsOf(values.thresholds) }
			: {}),
	}
}

const editorOwnedQueryFields = [
	"metric",
	"event_name",
	"aggregation",
	"property",
	"group_by",
	"filters",
	"interval",
	"min_interval",
	"per",
	"metrics",
	"value_buckets",
	"order_by",
	"limit",
	"cohort",
	"actor_kind",
	"stream",
	"horizon_days",
	"acquisition_dimension",
	"acquisition_value",
]

/** Panel types drawn as a chart with a value axis. */
export function isChart(type: PanelFormValues["type"]) {
	return type === "timeseries" || type === "bar"
}

function displayOf(
	values: PanelFormValues,
	keepsMetrics: boolean
): PanelDisplay | undefined {
	const columns: Record<string, ColumnDisplay> = {}
	if (usesColumns(values)) {
		if (values.type === "table") {
			for (const key of values.groupBy) {
				const label = values.groupLabels[key] ?? ""
				if (label !== "") {
					columns[key] = { label }
				}
			}
		}
		for (const metric of values.metrics) {
			const column = columnDisplayOf(metric)
			if (Object.keys(column).length > 0) {
				columns[metric.key] = column
			}
		}
	}
	return pruneDisplay({
		columns,
		format: values.format !== defaultFormatChoice ? values.format : undefined,
		decimals: values.decimals !== "" ? Number(values.decimals) : undefined,
		reduce: values.type === "stat" && !keepsMetrics ? values.reduce : undefined,
		thresholds:
			values.type === "stat" ? thresholdsOf(values.thresholds) : undefined,
		y_axis: isChart(values.type)
			? {
					...(values.yMin !== "" ? { min: Number(values.yMin) } : {}),
					...(values.yMax !== "" ? { max: Number(values.yMax) } : {}),
				}
			: undefined,
		value_format: values.valueFormat,
		donut: values.type === "pie" ? values.donut : undefined,
		legend:
			hasLegend(values.type) && values.legend !== defaultLegend(values.type)
				? values.legend
				: undefined,
		smooth: values.type === "timeseries" && values.smooth ? true : undefined,
		show_values:
			values.type === "pie" && values.showValues !== noSliceLabels
				? values.showValues
				: undefined,
		max_slices:
			values.type === "pie" && values.maxSlices !== ""
				? Number(values.maxSlices)
				: undefined,
		series_name:
			isChart(values.type) &&
			values.groupBy.length === 0 &&
			values.seriesName !== ""
				? values.seriesName
				: undefined,
		color_scale: values.type === "heatmap" ? values.colorScale : undefined,
		value_labels:
			values.type === "stat"
				? undefined
				: Object.fromEntries(
						values.valueLabels.map(({ raw, label }) => [raw, label])
					),
	})
}

/**
 * Turns valid form values into the part of a panel the editor owns. Without an
 * event name the query counts every event through a filter on `event_name`, as
 * the backend wants exactly one of the two.
 */
/**
 * Whether the form's group-by, property, metric columns, filters or cohort filters read `actor_id`,
 * so the panel needs the actor kind those ids belong to.
 */
export function formReadsActorId(values: PanelFormValues): boolean {
	return queryReadsActorId(formToPanelChanges(values).query)
}

export function formToPanelChanges(
	values: PanelFormValues,
	existing?: PanelQuery
): Pick<DataPanel, "title" | "type" | "query" | "display" | "description"> {
	const isTable = values.type === "table"
	const isPie = values.type === "pie"
	const isHeatmap = values.type === "heatmap"
	const isMetrics = values.source === "metrics"
	const isActors = values.source === "actors"
	const isUsage = !isMetrics && existing?.source === "usage"
	const isMulti = isMultiSeries(values) && !isUsage
	const replacesSource =
		isMetrics ||
		isActors ||
		existing?.source === "metrics" ||
		existing?.source === "actors"
	const actorFamily = isActors
		? singleActorFamily(measuresOf(values))
		: undefined
	const keepsMetrics =
		values.type === "stat" &&
		(existing?.metrics !== undefined ||
			values.aggregation === "share_of_cohort")
	const isWholeRange = isTable || isPie || keepsMetrics || isMulti
	const filters = values.filters.map(toPanelFilter)
	const choosesEvents =
		values.eventName !== "" ||
		filters.some((filter) => filter.property === "event_name")
	const query: PanelQuery = Object.fromEntries(
		Object.entries(existing ?? {}).filter(
			([field]) =>
				!editorOwnedQueryFields.includes(field) &&
				!(field === "source" && replacesSource)
		)
	)
	if (isMetrics) {
		query.source = "metrics"
		query.metric = values.metric
	} else if (isActors) {
		query.source = "actors"
	} else if (replacesSource) {
		query.source = "events"
	}
	const readsProperty = !isMetrics && !isActors
	if (isHeatmap) {
		query.value_buckets = Number(values.valueBuckets)
		query.interval = values.interval
		if (values.minInterval !== "none") {
			query.min_interval = values.minInterval
		}
	} else if (isTable || isMulti) {
		query.metrics = values.metrics.map((metric) => ({
			key: metric.key,
			aggregation: metric.aggregation,
			...(readsProperty &&
			acceptsProperty(metric.aggregation) &&
			metric.property !== ""
				? { property: metric.property }
				: {}),
			...(metric.aggregation === "rate" ? { per: metric.per } : {}),
		}))
		if (isMulti) {
			query.interval = values.interval
			if (values.minInterval !== "none") {
				query.min_interval = values.minInterval
			}
		}
	} else if (isPie || keepsMetrics) {
		query.metrics = [
			{
				key:
					values.metrics.at(0)?.key ??
					existing?.metrics?.at(0)?.key ??
					singleValueKey,
				aggregation: values.aggregation,
				...(readsProperty &&
				acceptsProperty(values.aggregation) &&
				values.property !== ""
					? { property: values.property }
					: {}),
				...(values.aggregation === "rate" ? { per: values.per } : {}),
			},
		]
	} else {
		query.aggregation = values.aggregation
		query.interval = values.interval
		if (values.aggregation === "rate") {
			query.per = values.per
		}
		if (values.minInterval !== "none") {
			query.min_interval = values.minInterval
		}
	}
	if (!isMetrics && !isActors && values.eventName !== "") {
		query.event_name = values.eventName
	}
	if (
		readsProperty &&
		!isWholeRange &&
		acceptsProperty(values.aggregation) &&
		values.property !== ""
	) {
		query.property = values.property
	}
	if (!isHeatmap && values.groupBy.length > 0) {
		query.group_by = values.groupBy
	}
	const allFilters =
		choosesEvents || isUsage || isMetrics || isActors
			? filters
			: [allEventsFilter, ...filters]
	if (allFilters.length > 0) {
		query.filters = allFilters
	}
	if (isTable || isPie) {
		if (values.orderBy !== "") {
			query.order_by = { by: values.orderBy, direction: values.orderDirection }
		}
		if (values.limit !== "") {
			query.limit = Number(values.limit)
		}
	}
	if (!isMetrics && !isActors && values.cohortEvent !== "") {
		query.cohort = {
			event_name: values.cohortEvent,
			...(values.cohortFilters.length > 0
				? { filters: values.cohortFilters.map(toPanelFilter) }
				: {}),
		}
	}
	if (isActors) {
		query.actor_kind = values.actorKind
		if (values.stream !== "") {
			query.stream = values.stream
		}
		if (actorFamily === "cohort" && values.horizonDays !== "") {
			query.horizon_days = [Number(values.horizonDays)]
		}
		if (actorFamily === "cohort" && values.acquisitionDimension !== "") {
			query.acquisition_dimension = values.acquisitionDimension
			if (values.acquisitionGroup === "none") {
				query.acquisition_value = { present: false }
			} else if (values.acquisitionGroup === "value") {
				query.acquisition_value = {
					present: true,
					value: values.acquisitionValue,
				}
			}
		}
	} else if (!isMetrics && queryReadsActorId(query)) {
		query.actor_kind = values.actorKind
	}
	return {
		title: values.title.trim(),
		description: values.description === "" ? undefined : values.description,
		type: values.type,
		query,
		display: displayOf(values, keepsMetrics),
	}
}
