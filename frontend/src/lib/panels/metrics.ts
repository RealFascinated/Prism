import {
	aggregationLabels,
	aggregations,
	type Aggregation,
	isMetricSource,
} from "@/lib/panels/aggregations"
import type { DataPanel } from "@/lib/dashboard/dashboards"

const metricKinds = ["counter", "gauge", "histogram"] as const

export type MetricKind = (typeof metricKinds)[number]

/** The aggregations each kind of metric can be reduced with, best default first; mirrors the backend. */
const kindAggregations: Record<MetricKind, readonly Aggregation[]> = {
	counter: ["rate", "sum", "avg", "min", "max", "latest"],
	gauge: ["avg", "latest", "min", "max"],
	histogram: ["p95", "p50", "p90", "p99", "avg", "min", "max", "sum", "rate"],
}

/** Every aggregation a metrics query accepts, for a metric whose kind is not known yet. */
const allMetricAggregations: readonly Aggregation[] = aggregations.filter(
	(aggregation) => isMetricSource(aggregation)
)

/** The kind named by the API, or undefined for a kind this version does not know. */
export function parseMetricKind(kind: string | undefined) {
	return metricKinds.find((known) => known === kind)
}

/** The aggregations the metric's kind supports, or all metric aggregations when the kind is not known. */
export function metricAggregationsFor(
	kind: MetricKind | undefined
): readonly Aggregation[] {
	return kind ? kindAggregations[kind] : allMetricAggregations
}

/** The aggregations a metric of this kind offers, by label; every metric aggregation when the kind is unknown. */
export function metricAggregationLabels(kind: MetricKind | undefined) {
	return Object.fromEntries(
		metricAggregationsFor(kind).map((aggregation) => [
			aggregation,
			aggregationLabels[aggregation],
		])
	) as Record<Aggregation, string>
}

export function defaultMetricAggregation(
	kind: MetricKind | undefined
): Aggregation {
	return metricAggregationsFor(kind)[0]
}

/** The quick chart of a metric: its default aggregation over the metric's series, as the panel viewer runs it. */
export function metricChartPanel(
	metric: string,
	aggregation: Aggregation
): DataPanel {
	return {
		id: "metric-chart",
		title: metric,
		type: "timeseries",
		grid: { x: 0, y: 0, w: 24, h: 8 },
		query: {
			source: "metrics",
			metric,
			aggregation,
			...(aggregation === "rate" ? { per: "1m" } : {}),
			interval: "auto",
			min_interval: "1m",
		},
		display: { format: "number" },
	}
}
