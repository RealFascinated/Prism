import { isAdditiveActorMeasure } from "@/lib/panels/actor-measures"

/** Every aggregation the query layer accepts; mirrors the backend's aggregation enum. */
export const aggregations = [
	"count",
	"rate",
	"sum",
	"avg",
	"min",
	"max",
	"unique_actors",
	"unique",
	"latest",
	"earliest",
	"p50",
	"p90",
	"p95",
	"p99",
	"first_seen",
	"last_seen",
	"share_of_cohort",
] as const

export type Aggregation = (typeof aggregations)[number]

type AggregationCapabilities = {
	/** Buckets add up to the whole range: a count of events or a sum of a property. */
	additive: boolean
	/** Needs a cohort or all actors as the whole, so only a table column offers it. */
	tableOnly: boolean
	/** Reads a property instead of the event value. */
	acceptsProperty: boolean
	/** A metrics query accepts it as the reduction of a metric's series. */
	metricSource: boolean
}

const aggregationCapabilities: Record<Aggregation, AggregationCapabilities> = {
	count: {
		additive: true,
		tableOnly: false,
		acceptsProperty: false,
		metricSource: false,
	},
	rate: {
		additive: false,
		tableOnly: false,
		acceptsProperty: false,
		metricSource: true,
	},
	sum: {
		additive: true,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	avg: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	min: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	max: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	unique_actors: {
		additive: false,
		tableOnly: false,
		acceptsProperty: false,
		metricSource: false,
	},
	unique: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: false,
	},
	latest: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	earliest: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: false,
	},
	p50: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	p90: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	p95: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	p99: {
		additive: false,
		tableOnly: false,
		acceptsProperty: true,
		metricSource: true,
	},
	first_seen: {
		additive: false,
		tableOnly: true,
		acceptsProperty: false,
		metricSource: false,
	},
	last_seen: {
		additive: false,
		tableOnly: true,
		acceptsProperty: false,
		metricSource: false,
	},
	share_of_cohort: {
		additive: false,
		tableOnly: true,
		acceptsProperty: false,
		metricSource: false,
	},
}

function capabilityOf(
	aggregation: string | undefined
): AggregationCapabilities | undefined {
	return (aggregations as readonly string[]).includes(aggregation ?? "")
		? aggregationCapabilities[aggregation as Aggregation]
		: undefined
}

/** Whether buckets of this aggregation add up to the whole range; unknown aggregations do not. */
export function isAdditive(aggregation: string | undefined): boolean {
	return (
		capabilityOf(aggregation)?.additive ?? isAdditiveActorMeasure(aggregation)
	)
}

/** Whether only a table column can offer this aggregation; unknown aggregations do not. */
export function isTableOnly(aggregation: string | undefined): boolean {
	return capabilityOf(aggregation)?.tableOnly ?? false
}

/** Whether this aggregation reads a property instead of the event value; actor measures never do. */
export function acceptsProperty(aggregation: string | undefined): boolean {
	return capabilityOf(aggregation)?.acceptsProperty ?? false
}

/** Whether a metrics query accepts this aggregation as the reduction of a metric's series. */
export function isMetricSource(aggregation: string | undefined): boolean {
	return capabilityOf(aggregation)?.metricSource ?? false
}

export const aggregationLabels: Record<Aggregation, string> = {
	count: "Count",
	rate: "Rate",
	sum: "Sum",
	avg: "Average",
	min: "Minimum",
	max: "Maximum",
	unique_actors: "Unique actors",
	unique: "Unique values",
	latest: "Latest",
	earliest: "Earliest",
	p50: "Median (p50)",
	p90: "p90",
	p95: "p95",
	p99: "p99",
	first_seen: "First seen",
	last_seen: "Last seen",
	share_of_cohort: "Share of cohort",
}

/** Aggregations a stat or pie can show as one whole-range number: everything a series offers plus share of cohort. */
export const singleValueAggregationLabels = Object.fromEntries(
	Object.entries(aggregationLabels).filter(
		([aggregation]) =>
			aggregation === "share_of_cohort" || !isTableOnly(aggregation)
	)
) as Record<Aggregation, string>

export const timeSeriesAggregationLabels = Object.fromEntries(
	Object.entries(aggregationLabels).filter(
		([aggregation]) => !isTableOnly(aggregation)
	)
) as Record<Aggregation, string>

export function requiresProperty(aggregation: string | undefined) {
	return aggregation === "unique"
}
