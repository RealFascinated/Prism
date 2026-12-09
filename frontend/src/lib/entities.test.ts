import { describe, expect, test } from "bun:test"
import {
	isInstanceAdmin,
	toMetricsLocation,
	toOrg,
	toProject,
} from "./entities"

describe("toOrg", () => {
	test("returns the org when every required field is present", () => {
		const org = { id: "1", slug: "acme", name: "Acme", role: "OWNER" } as const
		expect(toOrg(org)).toEqual(org)
	})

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

describe("isInstanceAdmin", () => {
	test("is true only for the admin role", () => {
		expect(isInstanceAdmin({ role: "ADMIN" })).toBe(true)
		expect(isInstanceAdmin({ role: "USER" })).toBe(false)
		expect(isInstanceAdmin(null)).toBe(false)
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
