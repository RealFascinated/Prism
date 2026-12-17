import { describe, expect, test } from "bun:test"
import { toOrg } from "./entities"

describe("toOrg", () => {
	test("throws naming the missing field", () => {
		expect(() => toOrg({ id: "1", name: "Acme", role: "OWNER" })).toThrow(
			'missing "slug"'
		)
	})
})
