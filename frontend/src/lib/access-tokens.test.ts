import { describe, expect, test } from "bun:test"
import {
	displayScopes,
	expiryDays,
	mcpAddCommand,
	selectedScopes,
} from "./access-tokens"

describe("expiryDays", () => {
	test("maps each choice to days", () => {
		expect(expiryDays("30")).toBe(30)
		expect(expiryDays("90")).toBe(90)
		expect(expiryDays("365")).toBe(365)
	})

	test("sends no days for never", () => {
		expect(expiryDays("never")).toBeUndefined()
	})
})

describe("selectedScopes", () => {
	test("write includes read", () => {
		expect(selectedScopes(false, true)).toEqual([
			"dashboards:read",
			"dashboards:write",
		])
	})

	test("read alone and nothing", () => {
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

describe("mcpAddCommand", () => {
	test("builds the claude command", () => {
		expect(mcpAddCommand("https://prism.example.com", "prm_abc")).toBe(
			'claude mcp add --transport http prism https://prism.example.com/api/mcp --header "Authorization: Bearer prm_abc"'
		)
	})
})
