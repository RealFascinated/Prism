import type { FormatId } from "@/lib/format/formats"

/**
 * The measures an `actors` panel reports, mirroring the backend's `ActorMetric`. The query endpoint takes them in
 * `aggregation` or a column's `aggregation`, and the generated schema does not list them, so they are kept here.
 */
export const actorMeasureIds = [
	"dau",
	"wau",
	"mau",
	"stickiness",
	"new_actors",
	"returning_actors",
	"new_entries",
	"returning_entries",
	"first_seen",
	"last_seen",
	"cohort_size",
	"retained_actors",
	"retention",
	"churn",
	"sessions",
	"starters",
	"sessions_per_actor",
	"avg_session_ms",
	"median_session_ms",
	"connected_ms",
	"active_ms",
	"ccu",
	"pcu",
] as const

export type ActorMeasure = (typeof actorMeasureIds)[number]

/** The query shape a measure computes; one panel mixes measures of one family only. */
const actorFamilies = [
	"daily",
	"cohort",
	"session",
	"lifecycle",
	"observed",
] as const
export type ActorFamily = (typeof actorFamilies)[number]

const actorFamilyOfMeasure: Record<ActorMeasure, ActorFamily> = {
	dau: "daily",
	wau: "daily",
	mau: "daily",
	stickiness: "daily",
	new_actors: "daily",
	returning_actors: "daily",
	new_entries: "daily",
	returning_entries: "daily",
	first_seen: "observed",
	last_seen: "observed",
	cohort_size: "cohort",
	retained_actors: "cohort",
	retention: "cohort",
	churn: "cohort",
	sessions: "session",
	starters: "session",
	sessions_per_actor: "session",
	avg_session_ms: "session",
	median_session_ms: "session",
	connected_ms: "lifecycle",
	active_ms: "lifecycle",
	ccu: "lifecycle",
	pcu: "lifecycle",
}

export const actorMeasureLabels: Record<ActorMeasure, string> = {
	dau: "Daily active actors",
	wau: "Weekly active actors",
	mau: "Monthly active actors",
	stickiness: "Stickiness",
	new_actors: "New actors",
	returning_actors: "Returning actors",
	new_entries: "New entries",
	returning_entries: "Returning entries",
	first_seen: "First seen",
	last_seen: "Last seen",
	cohort_size: "Cohort size",
	retained_actors: "Retained actors",
	retention: "Retention",
	churn: "Churn",
	sessions: "Sessions",
	starters: "Session starters",
	sessions_per_actor: "Sessions per actor",
	avg_session_ms: "Average session",
	median_session_ms: "Median session",
	connected_ms: "Connected time",
	active_ms: "Active time",
	ccu: "Concurrent actors",
	pcu: "Peak concurrent actors",
}

/** Measures whose daily values add up over a range: counts of arrivals and sessions, and time totals. */
const additiveActorMeasures: ReadonlySet<ActorMeasure> = new Set([
	"new_actors",
	"returning_actors",
	"new_entries",
	"returning_entries",
	"sessions",
	"starters",
	"connected_ms",
	"active_ms",
])

/** Display format a measure's values read best in; the editor applies it until the user picks another. */
export const actorMeasureFormats: Partial<Record<ActorMeasure, FormatId>> = {
	stickiness: "percent_unit",
	retention: "percent_unit",
	churn: "percent_unit",
	avg_session_ms: "duration_ms",
	median_session_ms: "duration_ms",
	connected_ms: "duration_ms",
	active_ms: "duration_ms",
	first_seen: "datetime",
	last_seen: "datetime",
}

export const minHorizonDays = 1
export const maxHorizonDays = 365

/** The only interval actor series accept: daily buckets, or automatic, which resolves to days. */
export const actorIntervals = ["auto", "1d"] as const

export const defaultActorMeasure: ActorMeasure = "dau"

/** Whether a name is an actor measure, as opposed to an event or metric aggregation. */
export function isActorMeasure(name: string | undefined): name is ActorMeasure {
	return (actorMeasureIds as readonly string[]).includes(name ?? "")
}

/** Whether an actor measure's daily values add up over a range; false for anything that is not an actor measure. */
export function isAdditiveActorMeasure(name: string | undefined): boolean {
	return isActorMeasure(name) && additiveActorMeasures.has(name)
}

/**
 * Whether a family is one value over the whole range rather than a series: session and observed measures have no
 * interval, so the editor hides the interval and the panel cannot be a time series or bar.
 */
export function isWholeRangeFamily(family: ActorFamily | undefined): boolean {
	return family === "session" || family === "observed"
}

/**
 * The format an actor column or panel should carry after its measure changes. A format the user picked by hand is
 * kept; one that is still the default or the previous measure's format moves to the new measure's format, or back to
 * the default when the new measure has none.
 *
 * @param currentFormat The format now selected, including the default choice
 * @param previousMeasure The measure being replaced
 * @param nextMeasure The measure being chosen
 * @param defaultFormat The choice that means "no format"
 * @returns The format to select
 */
export function formatAfterActorMeasureChange(
	currentFormat: FormatId | "default",
	previousMeasure: string | undefined,
	nextMeasure: string,
	defaultFormat: FormatId | "default"
): FormatId | "default" {
	const previousFormat = isActorMeasure(previousMeasure)
		? actorMeasureFormats[previousMeasure]
		: undefined
	const isStale =
		currentFormat === defaultFormat ||
		(previousFormat !== undefined && currentFormat === previousFormat)
	if (!isStale) {
		return currentFormat
	}
	return isActorMeasure(nextMeasure)
		? (actorMeasureFormats[nextMeasure] ?? defaultFormat)
		: defaultFormat
}

/** The family of the measures, or undefined when they mix families or include a non-actor name. */
export function singleActorFamily(
	names: readonly (string | undefined)[]
): ActorFamily | undefined {
	const families = new Set(
		names.map((name) =>
			isActorMeasure(name) ? actorFamilyOfMeasure[name] : undefined
		)
	)
	if (families.size !== 1) {
		return undefined
	}
	return [...families][0]
}
