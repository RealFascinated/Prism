import { z } from "zod"
import { cohortPeriods } from "../cohort-table"
import { gamePageSearchSchema } from "./game-page"
import { type PlayerQueryTemplate, playerScope } from "./players"

/** The smallest cohort the retention page reports; smaller cohorts are hidden. */
export const retentionMinimumCohort = 20

/** The horizons the page offers, in days. */
export const retentionHorizonChoices = [7, 14, 30, 60, 90] as const

/** The retention variants the matrix computes. */
export const retentionVariants = ["exact", "rolling", "survival"] as const

/** The keys a cohort can be split by: the project type's split keys and the dropped-off state. */
export const cohortSplitKeys = [
	"join_host",
	"country",
	"platform",
	"server",
	"dropped_off",
] as const

export const cohortSplitSchema = z.enum(cohortSplitKeys)

export type CohortSplit = z.infer<typeof cohortSplitSchema>

/**
 * The search state of the Retention page, on top of the shared game page state. A value that
 * does not parse falls back to its default, like the shared state does.
 */
export const retentionSearchSchema = gamePageSearchSchema.extend({
	period: z.enum(cohortPeriods).catch("day"),
	variant: z.enum(retentionVariants).catch("exact"),
	horizon: z.number().int().min(1).max(365).catch(30),
	split: cohortSplitSchema.optional().catch(undefined),
	/** The group of the split the cohorts narrow to; ignored without a split. */
	filter: z.string().min(1).max(253).optional().catch(undefined),
})

export type RetentionSearch = z.infer<typeof retentionSearchSchema>

/**
 * The retention matrix request for the page's search state, without its range. The server
 * filter narrows the cohorts to players who visited that server. The group filter is applied to
 * the answer's rows, so every group keeps its chip while one is chosen.
 *
 * @param search the page's validated search state
 */
export function retentionTemplate(
	search: RetentionSearch
): PlayerQueryTemplate {
	return {
		...playerScope(search.server),
		aggregation: "retention_curve",
		cohort_matrix: {
			period: search.period,
			variant: search.variant,
			horizon_days: search.horizon,
			minimum_cohort: retentionMinimumCohort,
			...(search.split === undefined ? {} : { split: search.split }),
		},
	}
}

/**
 * The average return interval request, without its range. It reads the network unless the
 * server filter narrows it.
 *
 * @param serverId the server the page is scoped to, or undefined for the network
 */
export function returnIntervalTemplate(
	serverId: string | undefined
): PlayerQueryTemplate {
	return { ...playerScope(serverId), aggregation: "average_return_interval" }
}

/**
 * The group filter the page applies to the answer's rows: the chosen group, but only while a split
 * is chosen, since the filter names a group of that split.
 *
 * @param search the page's validated search state
 */
export function activeGroupFilter(search: RetentionSearch): string | undefined {
	return search.split === undefined ? undefined : search.filter
}
