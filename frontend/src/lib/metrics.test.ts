import { describe, expect, test } from "bun:test"
import { metricAggregationsFor, metricChartPanel } from "./metrics"

describe("metricAggregationsFor", () => {
	test("gauges never offer rate or sum, histograms have percentiles and no latest, an unknown kind offers every metric aggregation in query order", () => {
		expect([...metricAggregationsFor("gauge")].map(String).sort()).toEqual(
			["avg", "latest", "max", "min"].sort()
		)
		const histogram = metricAggregationsFor("histogram")
		for (const aggregation of ["p50", "p90", "p95", "p99", "sum", "rate"]) {
			expect(histogram).toContain(aggregation as never)
		}
		expect(histogram).not.toContain("latest")
		expect(metricAggregationsFor(undefined)).toEqual([
			"rate",
			"sum",
			"avg",
			"min",
			"max",
			"latest",
			"p50",
			"p90",
			"p95",
			"p99",
		])
	})
})

describe("metricChartPanel", () => {
	test("gives a rate its per-minute unit and other aggregations none", () => {
		const rate = metricChartPanel("http_requests", "rate")
		expect(rate.query).toMatchObject({
			source: "metrics",
			metric: "http_requests",
			aggregation: "rate",
			per: "1m",
		})
		expect(metricChartPanel("memory", "latest").query.per).toBeUndefined()
	})
})
