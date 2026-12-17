import { describe, expect, test } from "bun:test"
import {
	countryShapes,
	countryValuesOf,
	shadeOf,
	shadeRangesOf,
} from "./country-map"
import {
	type EntrantGroup,
	orderedGroups,
	unattributedGroup,
	unknownGroup,
} from "./queries/players"

/**
 * An entrant group with only the figures the map reads.
 *
 * @param group the group value
 * @param cohortSize the group's new players, or null when unknown
 */
function groupOf(group: string, cohortSize: number | null): EntrantGroup {
	return { group, cohortSize, retention: null, immatureCohorts: null }
}

describe("shadeOf", () => {
	test("splits 1 to the largest value into even whole-number classes", () => {
		const shades = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10].map((value) =>
			shadeOf(value, 10)
		)
		expect(shades).toEqual([0, 0, 1, 1, 2, 2, 3, 3, 4, 4])
	})

	test("gives no class to a country without players or a map without any", () => {
		expect(shadeOf(0, 10)).toBeNull()
		expect(shadeOf(5, 0)).toBeNull()
	})

	test("puts the largest value in the top class when it has fewer players than classes", () => {
		expect(shadeOf(2, 2)).toBe(1)
		expect(shadeOf(1, 2)).toBe(0)
	})
})

describe("shadeRangesOf", () => {
	test("matches the classes shadeOf assigns to each value", () => {
		for (const maximum of [1, 2, 3, 7, 10, 96]) {
			const ranges = shadeRangesOf(maximum)
			for (let value = 1; value <= maximum; value++) {
				const range = ranges[shadeOf(value, maximum) ?? -1]
				expect(value).toBeGreaterThanOrEqual(range.lower)
				expect(value).toBeLessThanOrEqual(range.upper)
			}
		}
	})

	test("covers 1 to the largest value without gaps", () => {
		expect(shadeRangesOf(10)).toEqual([
			{ lower: 1, upper: 2 },
			{ lower: 3, upper: 4 },
			{ lower: 5, upper: 6 },
			{ lower: 7, upper: 8 },
			{ lower: 9, upper: 10 },
		])
	})
})

describe("countryValuesOf", () => {
	test("joins only country codes, leaving missing groups and uncounted rows out", () => {
		const values = countryValuesOf([
			groupOf("FR", 40),
			groupOf("DE", 12),
			groupOf(unknownGroup, 9),
			groupOf(unattributedGroup, 4),
			groupOf("us", 3),
			groupOf("GB", null),
		])
		expect([...values.entries()]).toEqual([
			["FR", 40],
			["DE", 12],
		])
	})
})

describe("orderedGroups", () => {
	test("lists the largest group first and missing values last", () => {
		const ordered = orderedGroups([
			groupOf(unknownGroup, 500),
			groupOf("DE", 12),
			groupOf("FR", 40),
			groupOf(unattributedGroup, 90),
		]).map((group) => group.group)
		expect(ordered).toEqual(["FR", "DE", unknownGroup, unattributedGroup])
	})
})

describe("countryShapes", () => {
	test("has one outline per country code, so a code joins to exactly one shape", () => {
		const codes = countryShapes.map((shape) => shape.code)
		expect(new Set(codes).size).toBe(codes.length)
		for (const code of codes) {
			expect(code).toMatch(/^[A-Z]{2}$/)
		}
	})
})
