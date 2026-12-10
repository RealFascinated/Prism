import { describe, expect, test } from "bun:test"
import { substituteVariables } from "./dashboards"

describe("substituteVariables", () => {
	const query = {
		event_name: "purchase",
		aggregation: "count" as const,
		filters: [{ property: "plan", op: "eq" as const, value: "${plan}" }],
		cohort: {
			event_name: "signup",
			filters: [
				{ property: "region", op: "in" as const, value: "${region}" },
				{ property: "tier", op: "eq" as const, value: "${tier}" },
			],
		},
	}

	test("fills variables in filters and cohort filters", () => {
		const result = substituteVariables(query, {
			plan: "pro",
			region: "eu",
			tier: "gold",
		})
		expect(result.filters?.[0].value).toBe("pro")
		expect(result.cohort?.filters).toEqual([
			{ property: "region", op: "in", value: ["eu"] },
			{ property: "tier", op: "eq", value: "gold" },
		])
	})

	test("drops cohort filters whose variable has no value", () => {
		const result = substituteVariables(query, { plan: "pro", region: "" })
		expect(result.cohort?.filters).toEqual([])
	})
})
