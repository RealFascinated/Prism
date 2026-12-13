import { describe, expect, test } from "bun:test"
import { toMetricsLocation, toOrg, toProject } from "./entities"

describe("toOrg", () => {
	test("throws naming the missing field", () => {
		expect(() => toOrg({ id: "1", name: "Acme", role: "OWNER" })).toThrow(
			'missing "slug"'
		)
	})
})

describe("toProject", () => {
	test("rejects a project without a retention", () => {
		expect(() =>
			toProject({
				id: "1",
				orgId: "2",
				slug: "web",
				name: "Web",
				role: "ADMIN",
			})
		).toThrow('missing "retentionDays"')
	})
})

describe("toMetricsLocation", () => {
	test("requires the project and the definition", () => {
		expect(() =>
			toMetricsLocation({ projectId: "p", projectSlug: "s" })
		).toThrow('"definition"')
		expect(
			toMetricsLocation({ projectId: "p", projectSlug: "s", definition: {} })
		).toEqual({ projectId: "p", projectSlug: "s", definition: {} })
	})
})
