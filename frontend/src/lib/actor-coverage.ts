import type { components } from "@/api/schema"

export type ActorCoverage = components["schemas"]["ActorCoverageResponse"]

const dayMs = 86_400_000

/** The UTC day of an ISO date or date-time, as written in the response. */
function dayOf(instant: string): string {
	return instant.slice(0, 10)
}

/**
 * Short footer notes that say what an actor result covers: that its history is still building, where the observed
 * history starts, which days are still provisional and how many sessions are estimated or incomplete. An ordinary
 * result has no notes.
 *
 * @param coverage the coverage block of an `actors` response, or undefined for every other source
 * @return the notes in reading order, possibly empty
 */
export function actorCoverageNotes(
	coverage: ActorCoverage | undefined
): string[] {
	if (!coverage) {
		return []
	}
	const notes: string[] = []
	if (coverage.status === "building") {
		notes.push("History still building")
	}
	if (coverage.history_from && coverage.status !== "building") {
		notes.push(`Observed since ${dayOf(coverage.history_from)}`)
	}
	if (coverage.status === "partial") {
		notes.push("Earlier days not observed")
	}
	if (coverage.provisional_from) {
		notes.push(`Provisional from ${coverage.provisional_from}`)
	}
	const missingDays = coverage.gaps.reduce(
		(total, gap) =>
			total + (Date.parse(gap.to) - Date.parse(gap.from)) / dayMs + 1,
		0
	)
	if (missingDays > 0) {
		notes.push(`${missingDays} ${missingDays === 1 ? "day" : "days"} missing`)
	}
	if (coverage.estimated_sessions) {
		notes.push(`${coverage.estimated_sessions} estimated`)
	}
	if (coverage.incomplete_sessions) {
		notes.push(`${coverage.incomplete_sessions} incomplete`)
	}
	return notes
}
