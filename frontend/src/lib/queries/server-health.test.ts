import { expect, test } from "bun:test"
import { dailyChanges, healthChartsOf } from "./server-health"

test("Paper and Folia use their own tick gauge and MSPT keeps its percentiles and budget", () => {
	const paper = healthChartsOf("paper")
	const folia = healthChartsOf("folia")
	const paperTps = paper.find((chart) => chart.id === "tps")
	const foliaTps = folia.find((chart) => chart.id === "tps")
	expect(paperTps?.title).toBe("TPS")
	expect(paperTps?.lines).toEqual([
		{ name: "Average", metric: "minecraft.tps", aggregation: "avg" },
		{ name: "Lowest", metric: "minecraft.tps", aggregation: "min" },
	])
	expect(foliaTps?.title).toBe("Lowest region TPS")
	expect(foliaTps?.lines).toEqual([
		{ name: "Average", metric: "minecraft.region_tps_min", aggregation: "avg" },
		{ name: "Lowest", metric: "minecraft.region_tps_min", aggregation: "min" },
	])
	const mspt = paper.find((chart) => chart.id === "mspt")
	expect(mspt?.referenceLine).toBe(50)
	expect(mspt?.lines).toEqual([
		{ name: "P50", metric: "minecraft.mspt", aggregation: "p50" },
		{ name: "P90", metric: "minecraft.mspt", aggregation: "p90" },
		{ name: "P95", metric: "minecraft.mspt", aggregation: "p95" },
	])
})

test("daily disk changes compare each day with the day before and leave missing days empty", () => {
	expect(dailyChanges([null, 100, 125, 120, null, 140])).toEqual([
		null,
		null,
		25,
		-5,
		null,
		null,
	])
})
