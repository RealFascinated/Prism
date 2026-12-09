import { describe, expect, test } from "bun:test"
import { acceptInvitePath, toProjectGrants } from "./invites"

describe("toProjectGrants", () => {
	test("lists each selected project with its role", () => {
		expect(toProjectGrants("MEMBER", { a: "VIEWER", b: "EDITOR" })).toEqual([
			{ projectId: "a", role: "VIEWER" },
			{ projectId: "b", role: "EDITOR" },
		])
	})

	test("sends nothing for an admin invite", () => {
		expect(toProjectGrants("ADMIN", { a: "VIEWER" })).toEqual([])
	})

	test("sends nothing when no project is selected", () => {
		expect(toProjectGrants("MEMBER", {})).toEqual([])
	})
})

describe("acceptInvitePath", () => {
	test("encodes the token", () => {
		expect(acceptInvitePath("a b/c")).toBe("/accept-invite?token=a%20b%2Fc")
	})
})
