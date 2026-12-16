import { describe, expect, test } from "bun:test"
import {
	toMetricsLocation,
	toOrg,
	toProject,
	toProjectPack,
	toProjectType,
} from "./entities"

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
				type: "generic",
				role: "ADMIN",
			})
		).toThrow('missing "retentionDays"')
	})
})

describe("toProject type", () => {
	test("round-trips the stored type", () => {
		const response = {
			id: "1",
			orgId: "2",
			slug: "server",
			name: "Server",
			type: "minecraft",
			retentionDays: 395,
			role: "ADMIN" as const,
		}
		expect(toProject(response)).toEqual(response)
	})

	test("rejects a project without a type", () => {
		expect(() =>
			toProject({
				id: "1",
				orgId: "2",
				slug: "web",
				name: "Web",
				retentionDays: 395,
				role: "ADMIN",
			})
		).toThrow('missing "type"')
	})
})

describe("toProjectType", () => {
	test("keeps the type and label", () => {
		expect(toProjectType({ type: "generic", label: "Generic" })).toEqual({
			type: "generic",
			label: "Generic",
		})
	})

	test("rejects an entry without a label", () => {
		expect(() => toProjectType({ type: "generic" })).toThrow('missing "label"')
	})
})

describe("toProjectPack", () => {
	test("requires the lists the project page reads", () => {
		expect(() =>
			toProjectPack({ type: "generic", label: "Generic", pages: [] })
		).toThrow('missing "presets"')
	})

	test("keeps the pack's presets, events and metrics", () => {
		const pack = {
			type: "generic",
			label: "Generic",
			pages: [],
			presets: [{ id: "web", kind: "visitor", label: "Visitor" }],
			events: [],
			metrics: [],
		}
		expect(toProjectPack(pack)).toEqual(pack)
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
