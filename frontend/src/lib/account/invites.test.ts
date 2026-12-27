import { describe, expect, test } from "bun:test"
import { toProjectGrants } from "@/lib/account/invites"

describe("toProjectGrants", () => {
	test("lists each selected project with its role and skips projects without one", () => {
		expect(
			toProjectGrants("MEMBER", { a: "VIEWER", b: "EDITOR", c: undefined })
		).toEqual([
			{ projectId: "a", role: "VIEWER" },
			{ projectId: "b", role: "EDITOR" },
		])
	})

	test("sends nothing for an admin invite or when no project is selected", () => {
		expect(toProjectGrants("ADMIN", { a: "VIEWER" })).toEqual([])
		expect(toProjectGrants("MEMBER", {})).toEqual([])
	})
})
