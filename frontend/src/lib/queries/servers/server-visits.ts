import type { TimeRange } from "@/lib/format/time-range"
import {
	playerMetric,
	playerQuery,
	sessionTemplate,
} from "@/lib/queries/players/players"

/** The session metrics the server's visits are counted with; they share one query shape. */
const visitMetrics = [
	playerMetric.sessions,
	playerMetric.sessionsPerActor,
	playerMetric.avgSessionMs,
	playerMetric.medianSessionMs,
]

/**
 * The visit figures of one server over the range: visits, visits per player and their length.
 *
 * @param projectId the project from the route
 * @param serverId the server the page is scoped to
 * @param range the page range
 */
export function serverVisitsQuery(
	projectId: string,
	serverId: string,
	range: TimeRange
) {
	return playerQuery(projectId, sessionTemplate(visitMetrics, serverId), range)
}
