import { describe, expect, test } from "bun:test"
import {
	buildDomainRequest,
	buildDomainUpdateRequest,
	isDomainHostValid,
	normalizeDomainHost,
	withListedDomains,
} from "@/lib/games/domain-form"

describe("domain host normalisation", () => {
	test("lowercases, trims and drops a trailing dot", () => {
		expect(normalizeDomainHost("  Play.Example.COM. ")).toBe("play.example.com")
	})

	test.each([
		["play.example.com", true],
		["lobby-1.mc.example.org", true],
		["-bad.example.com", false],
		["bad-.example.com", false],
		["exa mple.com", false],
		["a..example.com", false],
		["", false],
	])("validates the shape of %p", (host, expected) => {
		expect(isDomainHostValid(host)).toBe(expected)
	})
})

describe("domain request building", () => {
	test("normalises the host and trims the label and notes", () => {
		expect(
			buildDomainRequest({
				host: " Play.Example.com ",
				displayName: " Main ",
				notes: " lobby entry ",
			})
		).toEqual({
			host: "play.example.com",
			display_name: "Main",
			notes: "lobby entry",
		})
	})

	test("an update carries the revision it was opened from", () => {
		expect(
			buildDomainUpdateRequest(
				{ host: "play.example.com", displayName: "", notes: "" },
				7
			)
		).toEqual({
			host: "play.example.com",
			display_name: "",
			notes: "",
			expected_revision: 7,
		})
	})
})

describe("domain table rows", () => {
	const analyticsRow = (label: string) => ({
		label,
		kind: "domain" as const,
		newPlayers: 4,
		eligible: 3,
		returned: 1,
		retention: 1 / 3,
		immature: 0,
	})

	test("a listed domain without joins in the range is added once as a zero row", () => {
		const rows = withListedDomains(
			[analyticsRow("play.example.com"), analyticsRow("old.example.net")],
			[
				{
					id: "a",
					host: "play.example.com",
					revision: 1,
					updated_at: "2026-12-01T00:00:00Z",
				},
				{
					id: "b",
					host: "lobby.example.com",
					revision: 1,
					updated_at: "2026-12-01T00:00:00Z",
				},
			]
		)
		expect(rows.map((row) => row.label).sort()).toEqual([
			"lobby.example.com",
			"old.example.net",
			"play.example.com",
		])
		expect(
			rows.find((row) => row.label === "lobby.example.com")?.newPlayers
		).toBe(0)
	})
})
