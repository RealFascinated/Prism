import { describe, expect, test } from "bun:test"
import {
	activeGroupFilter,
	retentionSearchSchema,
	retentionTemplate,
	returnIntervalTemplate,
} from "./retention"

const serverId = "019b1d12-7947-7aff-8112-3ae88fabc922"

describe("retentionTemplate", () => {
	test("builds the matrix request from the search state at the fixed minimum cohort", () => {
		const search = retentionSearchSchema.parse({
			period: "month",
			variant: "rolling",
			horizon: 90,
		})

		expect(retentionTemplate(search)).toEqual({
			source: "actors",
			actor_kind: "player",
			aggregation: "retention_curve",
			cohort_matrix: {
				period: "month",
				variant: "rolling",
				horizon_days: 90,
				minimum_cohort: 20,
			},
		})
	})

	test("names the split and narrows to a server only when chosen", () => {
		const search = retentionSearchSchema.parse({
			split: "join_host",
			server: serverId,
		})

		const template = retentionTemplate(search)

		expect(template.cohort_matrix?.split).toBe("join_host")
		expect(template.server_scope).toBe(serverId)
		expect(template).not.toHaveProperty("filters")
	})
})

describe("returnIntervalTemplate", () => {
	test("reads the network unless the server filter narrows it", () => {
		expect(returnIntervalTemplate(undefined)).toEqual({
			source: "actors",
			actor_kind: "player",
			aggregation: "average_return_interval",
		})
	})
})

describe("activeGroupFilter", () => {
	test("applies a chosen group only while a split is chosen", () => {
		expect(
			activeGroupFilter(
				retentionSearchSchema.parse({ split: "platform", filter: "java" })
			)
		).toBe("java")
		expect(
			activeGroupFilter(retentionSearchSchema.parse({ filter: "java" }))
		).toBeUndefined()
	})
})
