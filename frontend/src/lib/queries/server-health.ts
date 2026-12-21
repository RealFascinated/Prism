import type { TimeRange } from "@/lib/time-range"
import type { FormatId } from "@/lib/formats"
import {
	serverAnalyticsQuery,
	serverGaugeSeriesTemplate,
	serverGauge,
	serverMetric,
	type ServerAggregation,
	tickMetricOf,
} from "./server-analytics"

/** One line of a health chart: a metric reduced by an aggregation per bucket. */
export type HealthLine = {
	name: string
	metric: string
	aggregation: ServerAggregation
}

/** One health chart: the lines it draws and its shared formatting. */
export type HealthChart = {
	id: string
	title: string
	lines: HealthLine[]
	format: FormatId
	decimals: number
	/** A horizontal reference drawn when the chart has a meaningful budget or limit. */
	referenceLine?: number
}

/**
 * The health charts of a server. Folia's tick gauge is its lowest region TPS, since it has no
 * global TPS. The MSPT chart draws the median, 90th and 95th percentiles and the 50 ms tick
 * budget reference; the TPS chart draws the average and the lowest reading of each bucket to
 * expose dips.
 *
 * @param software the software the server registered with
 */
export function healthChartsOf(software: string | undefined): HealthChart[] {
	const tickMetric = tickMetricOf(software) ?? serverMetric.tps
	return [
		{
			id: "tps",
			title: software === "folia" ? "Lowest region TPS" : "TPS",
			lines: [
				{ name: "Average", metric: tickMetric, aggregation: "avg" },
				{ name: "Lowest", metric: tickMetric, aggregation: "min" },
			],
			format: "number",
			decimals: 1,
		},
		{
			id: "mspt",
			title: "MSPT",
			lines: [
				{ name: "P50", metric: serverMetric.mspt, aggregation: "p50" },
				{ name: "P90", metric: serverMetric.mspt, aggregation: "p90" },
				{ name: "P95", metric: serverMetric.mspt, aggregation: "p95" },
			],
			format: "number",
			decimals: 1,
			referenceLine: 50,
		},
		{
			id: "heap",
			title: "Heap used",
			lines: [
				{
					name: "Heap used",
					metric: serverGauge.heapUsedBytes,
					aggregation: "avg",
				},
			],
			format: "bytes",
			decimals: 1,
		},
		{
			id: "world",
			title: "Chunks and entities",
			lines: [
				{
					name: "Loaded chunks",
					metric: serverGauge.loadedChunks,
					aggregation: "avg",
				},
				{ name: "Entities", metric: serverGauge.entities, aggregation: "avg" },
			],
			format: "number",
			decimals: 0,
		},
	]
}

export const worldCharts = [
	{
		title: "Loaded chunks",
		metric: serverGauge.worldChunks,
		groupBy: "world",
		dailyChange: false,
	},
	{
		title: "Entities",
		metric: serverGauge.worldEntities,
		groupBy: "world",
		dailyChange: false,
	},
	{
		title: "Disk size change",
		metric: serverGauge.worldSizeBytes,
		groupBy: "world",
		dailyChange: true,
	},
	{
		title: "Mobs",
		metric: serverGauge.mobs,
		groupBy: "type",
		dailyChange: false,
	},
] as const

export type WorldChart = (typeof worldCharts)[number]

/** Milliseconds in a day, the bucket width and lookback lead-in of the daily disk change chart. */
const dayMilliseconds = 86_400_000

/**
 * The change of each bucket from the bucket before it. The first bucket has no earlier value, and
 * a bucket whose own value or previous value is missing has no change.
 *
 * @param values one value per daily bucket, oldest first
 */
export function dailyChanges(
	values: readonly (number | null)[]
): (number | null)[] {
	return values.map((value, index) => {
		const previous = values[index - 1]
		if (
			index === 0 ||
			typeof value !== "number" ||
			typeof previous !== "number" ||
			!Number.isFinite(value) ||
			!Number.isFinite(previous)
		) {
			return null
		}
		return value - previous
	})
}

export function worldChartQuery(
	projectId: string,
	serverId: string,
	range: TimeRange,
	chart: WorldChart
) {
	const template = serverGaugeSeriesTemplate(
		serverId,
		chart.metric,
		"latest",
		chart.groupBy
	)
	if (!chart.dailyChange) {
		return serverAnalyticsQuery(projectId, template, range)
	}
	return serverAnalyticsQuery(
		projectId,
		{ ...template, interval: "1d" },
		range,
		{ historyMilliseconds: dayMilliseconds }
	)
}
