import { describe, expect, test } from "bun:test"
import {
	defaultMetricAggregation,
	metricChartPanel,
	metricAggregationsFor,
	parseMetricKind,
} from "./metrics"
import { metricAggregationLabels } from "./panel-form"

describe("metricAggregationsFor", () => {
	test("counters sum, rate and read their deltas", () => {
		expect([...metricAggregationsFor("counter")].map(String).sort()).toEqual(
			["avg", "latest", "max", "min", "rate", "sum"].sort()
		)
	})

	test("gauges never sum or rate", () => {
		expect([...metricAggregationsFor("gauge")].map(String).sort()).toEqual(
			["avg", "latest", "max", "min"].sort()
		)
	})

	test("histograms offer percentiles and no latest", () => {
		const histogram = metricAggregationsFor("histogram")
		for (const aggregation of ["p50", "p90", "p95", "p99", "sum", "rate"]) {
			expect(histogram).toContain(aggregation as never)
		}
		expect(histogram).not.toContain("latest")
	})

	test("an unknown kind offers every metric aggregation and no event-only one", () => {
		const all = metricAggregationsFor(undefined)
		expect(all).toHaveLength(10)
		for (const aggregation of [
			"count",
			"unique",
			"unique_actors",
			"earliest",
		]) {
			expect(all).not.toContain(aggregation as never)
		}
	})

	test("the default is always allowed", () => {
		for (const kind of [undefined, "counter", "gauge", "histogram"] as const) {
			expect(metricAggregationsFor(kind)).toContain(
				defaultMetricAggregation(kind)
			)
		}
	})
})

describe("parseMetricKind", () => {
	test("accepts the three kinds and nothing else", () => {
		expect(parseMetricKind("gauge")).toBe("gauge")
		expect(parseMetricKind("summary")).toBeUndefined()
		expect(parseMetricKind(undefined)).toBeUndefined()
	})
})

describe("metricAggregationLabels", () => {
	test("labels exactly the allowed aggregations", () => {
		expect(Object.keys(metricAggregationLabels("gauge")).sort()).toEqual([
			"avg",
			"latest",
			"max",
			"min",
		])
	})
})

describe("metricChartPanel", () => {
	test("reads the metric as a time series and gives a rate its unit", () => {
		const rate = metricChartPanel("http_requests", "rate")
		expect(rate.type).toBe("timeseries")
		expect(rate.query).toMatchObject({
			source: "metrics",
			metric: "http_requests",
			aggregation: "rate",
			per: "1m",
		})
		expect(metricChartPanel("memory", "latest").query.per).toBeUndefined()
	})
})
