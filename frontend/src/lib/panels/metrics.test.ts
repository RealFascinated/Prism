import { describe, expect, test } from "bun:test"
import { metricChartPanel } from "@/lib/panels/metrics"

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
