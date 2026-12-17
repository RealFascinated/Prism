import {
	type EntrantGroup,
	otherGroup,
	retentionFigure,
	type RetentionFigure,
	unattributedGroup,
	unknownGroup,
} from "./queries/players"

/** The fewest players a group needs before its return rate is ranked against the others. */
export const retentionSampleFloor = 20

/**
 * Where a group sits in the ranking: `ranked` groups have a settled rate over the sample floor,
 * `too_few` settled groups are below it, `pending` groups have an immature cohort, `unknown`
 * groups have no players to read and `missing` groups are the missing-value rows, never ranked.
 */
export type RankingStatus =
	"ranked" | "too_few" | "pending" | "unknown" | "missing"

/** One row of a retention ranking. Only ranked rows have a rank number. */
export type RetentionRankRow = {
	group: EntrantGroup
	figure: RetentionFigure
	status: RankingStatus
	/** The 1-based position among the ranked rows; null for every other status. */
	rank: number | null
}

/** The groups that describe a missing value; they are listed after the named groups and never ranked. */
const missingGroups = new Set([unknownGroup, unattributedGroup, otherGroup])

/** The order the statuses list in: ranked rows first, missing-value rows last. */
const statusOrder: Record<RankingStatus, number> = {
	ranked: 0,
	too_few: 1,
	pending: 2,
	unknown: 3,
	missing: 4,
}

/**
 * The ranking status of a group from its settled figure and its cohort size.
 *
 * @param group the group's cohort figures
 * @param figure the group's retention figure
 * @param sampleFloor the fewest players a ranked group needs
 */
function statusOf(
	group: EntrantGroup,
	figure: RetentionFigure,
	sampleFloor: number
): RankingStatus {
	if (missingGroups.has(group.group)) {
		return "missing"
	}
	if (figure.state === "pending") {
		return "pending"
	}
	if (figure.state === "unknown") {
		return "unknown"
	}
	return (group.cohortSize ?? 0) >= sampleFloor ? "ranked" : "too_few"
}

/**
 * Ranks acquisition groups by their settled return rate. Ties go to the larger cohort, then to the
 * group name, so the order never changes between renders. Missing-value groups (Unknown,
 * Unattributed, Other) are listed after every named group and are never ranked.
 *
 * @param groups the groups of an acquisition cohort answer
 * @param sampleFloor the fewest players a group needs to be ranked
 */
export function rankRetention(
	groups: readonly EntrantGroup[],
	sampleFloor: number = retentionSampleFloor
): RetentionRankRow[] {
	const rows = groups.map((group) => {
		const figure = retentionFigure(group)
		return {
			group,
			figure,
			status: statusOf(group, figure, sampleFloor),
		}
	})
	rows.sort((first, second) => {
		const statusDifference =
			statusOrder[first.status] - statusOrder[second.status]
		if (statusDifference !== 0) {
			return statusDifference
		}
		const firstRate = first.figure.state === "value" ? first.figure.value : 0
		const secondRate = second.figure.state === "value" ? second.figure.value : 0
		if (firstRate !== secondRate) {
			return secondRate - firstRate
		}
		const cohortDifference =
			(second.group.cohortSize ?? 0) - (first.group.cohortSize ?? 0)
		if (cohortDifference !== 0) {
			return cohortDifference
		}
		if (first.group.group === second.group.group) {
			return 0
		}
		return first.group.group < second.group.group ? -1 : 1
	})
	let nextRank = 1
	return rows.map((row) => ({
		...row,
		rank: row.status === "ranked" ? nextRank++ : null,
	}))
}
