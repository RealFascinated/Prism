import { describe, expect, test } from "bun:test"
import { toProjectGrants } from "./invites"

describe("toProjectGrants", () => {
	test("lists each selected project with its role", () => {
		expect(toProjectGrants("MEMBER", { a: "VIEWER", b: "EDITOR" })).toEqual([
			{ projectId: "a", role: "VIEWER" },
			{ projectId: "b", role: "EDITOR" },
		])
	})

	test("sends nothing for an admin invite or when no project is selected", () => {
		expect(toProjectGrants("ADMIN", { a: "VIEWER" })).toEqual([])
		expect(toProjectGrants("MEMBER", {})).toEqual([])
	})
})
