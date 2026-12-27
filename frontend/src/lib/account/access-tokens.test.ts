import { describe, expect, test } from "bun:test"
import { displayScopes, selectedScopes } from "@/lib/account/access-tokens"

describe("selectedScopes", () => {
	test("write includes read, read alone and nothing", () => {
		expect(selectedScopes(false, true)).toEqual([
			"dashboards:read",
			"dashboards:write",
		])
		expect(selectedScopes(true, false)).toEqual(["dashboards:read"])
		expect(selectedScopes(false, false)).toEqual([])
	})
})

describe("displayScopes", () => {
	test("hides read next to write", () => {
		expect(displayScopes(["dashboards:read", "dashboards:write"])).toEqual([
			"dashboards:write",
		])
		expect(displayScopes(["dashboards:read"])).toEqual(["dashboards:read"])
	})
})
