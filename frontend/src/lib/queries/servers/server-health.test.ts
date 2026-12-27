import { expect, test } from "bun:test"
import { healthChartsOf } from "@/lib/queries/servers/server-health"

test("Paper and Folia read TPS from their own tick gauge", () => {
	const paperTps = healthChartsOf("paper").find((chart) => chart.id === "tps")
	const foliaTps = healthChartsOf("folia").find((chart) => chart.id === "tps")
	expect(new Set(paperTps?.lines.map((line) => line.metric))).toEqual(
		new Set(["minecraft.tps"])
	)
	expect(new Set(foliaTps?.lines.map((line) => line.metric))).toEqual(
		new Set(["minecraft.region_tps_min"])
	)
})
