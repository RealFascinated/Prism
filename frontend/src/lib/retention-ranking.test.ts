import { describe, expect, test } from "bun:test"
import type { EntrantGroup } from "./queries/players"
import { rankRetention } from "./retention-ranking"

/** A group with a settled figure over the given cohort. */
function settled(
	group: string,
	cohortSize: number,
	retention: number
): EntrantGroup {
	return { group, cohortSize, retention, immatureCohorts: 0 }
}

describe("retention ranking", () => {
	test("ranks settled groups over the sample floor by return rate, then cohort size, then name", () => {
		const ranked = rankRetention(
			[
				settled("SE", 30, 0.4),
				settled("DE", 50, 0.4),
				settled("FR", 40, 0.6),
				settled("NL", 30, 0.4),
			],
			20
		)
		expect(ranked.map((row) => [row.group.group, row.rank])).toEqual([
			["FR", 1],
			["DE", 2],
			["NL", 3],
			["SE", 4],
		])
	})

	test("a group below the sample floor is listed but never ranked, even with a higher rate", () => {
		const ranked = rankRetention(
			[settled("IS", 3, 1), settled("DE", 25, 0.2)],
			20
		)
		expect(
			ranked.map((row) => [row.group.group, row.status, row.rank])
		).toEqual([
			["DE", "ranked", 1],
			["IS", "too_few", null],
		])
	})

	test("pending and unknown groups are not ranked, and missing-value groups sort last", () => {
		const ranked = rankRetention(
			[
				{
					group: "unattributed",
					cohortSize: 40,
					retention: 0.9,
					immatureCohorts: 0,
				},
				{ group: "DE", cohortSize: 40, retention: null, immatureCohorts: 2 },
				{
					group: "unknown",
					cohortSize: 0,
					retention: null,
					immatureCohorts: 0,
				},
				settled("FR", 40, 0.3),
			],
			20
		)
		expect(
			ranked.map((row) => [row.group.group, row.status, row.rank])
		).toEqual([
			["FR", "ranked", 1],
			["DE", "pending", null],
			["unattributed", "missing", null],
			["unknown", "missing", null],
		])
	})
})
