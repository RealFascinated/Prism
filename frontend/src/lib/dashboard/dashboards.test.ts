import { describe, expect, test } from "bun:test"
import { substituteVariables } from "@/lib/dashboard/dashboard-variables"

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

	test("a gt or lt variable that is not a number drops its filter", () => {
		const numeric = {
			event_name: "purchase",
			aggregation: "count" as const,
			filters: [
				{ property: "items", op: "gt" as const, value: "${min}" },
				{ property: "items", op: "lt" as const, value: "${max}" },
			],
		}
		const result = substituteVariables(numeric, { min: "abc", max: "7" })
		expect(result.filters).toEqual([{ property: "items", op: "lt", value: 7 }])
	})
})
