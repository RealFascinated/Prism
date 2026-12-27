import { describe, expect, test } from "bun:test"
import {
	buildVoteSiteRequest,
	isVoteSiteValid,
	validateVoteSiteForm,
	type VoteSiteFormValues,
} from "@/lib/games/vote-site-form"

const reporterId = "0f0e1a2b-0000-4000-8000-000000000001"

const values = (
	overrides: Partial<VoteSiteFormValues> = {}
): VoteSiteFormValues => ({
	site: "example-vote-list",
	name: "Example Vote List",
	reporterId,
	enabled: true,
	...overrides,
})

describe("vote site name", () => {
	test.each([
		["example-vote-list", true],
		["Vote Site 2.0", true],
		["a_b", true],
		["9lives", true],
		["-leading", false],
		[" leading", false],
		["has/slash", false],
		["ünicode", false],
		["", false],
		["a".repeat(64), true],
		["a".repeat(65), false],
	])("validates %p as %p", (site, expected) => {
		expect(isVoteSiteValid(site)).toBe(expected)
	})
})

describe("vote site form checks", () => {
	test("a new site needs a valid name and a reporter", () => {
		expect(
			validateVoteSiteForm(values({ site: "bad/name", reporterId: "" }), true)
		).toEqual({
			site: expect.any(String),
			reporter: expect.any(String),
		})
	})

	test("an edit does not check the name, which cannot change", () => {
		expect(validateVoteSiteForm(values({ site: "bad/name" }), false)).toEqual(
			{}
		)
	})
})

describe("vote site request building", () => {
	test("an add trims the name and site", () => {
		expect(
			buildVoteSiteRequest(
				values({ site: " example-vote-list ", name: " Example " })
			)
		).toEqual({
			site: "example-vote-list",
			name: "Example",
			reporter_id: reporterId,
			enabled: true,
		})
	})
})
