import {
	type QueryClient,
	useQuery,
	useQueryClient,
} from "@tanstack/react-query"
import { eventNamesQuery, recentEventCountQuery } from "@/lib/queries/events"
import { metricsQuery } from "@/lib/queries/metrics"

/** How often a project with no data re-checks for its first event. */
const firstEventPollIntervalMs = 10_000

/** The answers the onboarding check reads; undefined while one is still loading. */
export type ProjectOnboardingAnswers = {
	eventNames: readonly unknown[] | undefined
	metrics: readonly unknown[] | undefined
	recentEventCount: number | undefined
}

/**
 * A project is new when it has no event name, no metric and no recent event. An answer that is
 * still loading counts as unknown, so a project is never called new before all of them are in.
 *
 * @param answers the event names, metrics and recent event count, each undefined until it loads
 */
export function isNewProject(answers: ProjectOnboardingAnswers): boolean {
	return (
		answers.eventNames?.length === 0 &&
		answers.metrics?.length === 0 &&
		answers.recentEventCount === 0
	)
}

/** The onboarding answers already in the cache. */
function cachedAnswers(
	queryClient: QueryClient,
	projectId: string
): ProjectOnboardingAnswers {
	return {
		eventNames: queryClient.getQueryData(eventNamesQuery(projectId).queryKey),
		metrics: queryClient.getQueryData(metricsQuery(projectId).queryKey),
		recentEventCount: queryClient.getQueryData(
			recentEventCountQuery(projectId).queryKey
		),
	}
}

/**
 * Loads what the onboarding check needs. Recent events are only counted when both lists are
 * empty, so a project with data does not pay for the extra query.
 *
 * @param queryClient the query client of the route context
 * @param projectId the project from the route
 */
export async function prefetchProjectOnboarding(
	queryClient: QueryClient,
	projectId: string
) {
	await Promise.all([
		queryClient.prefetchQuery(eventNamesQuery(projectId)),
		queryClient.prefetchQuery(metricsQuery(projectId)),
	])
	const { eventNames, metrics } = cachedAnswers(queryClient, projectId)
	if (eventNames?.length === 0 && metrics?.length === 0) {
		await queryClient.prefetchQuery(recentEventCountQuery(projectId))
	}
}

/**
 * Whether a project is still new. While it is, the answers re-check every few seconds; once any
 * of them has data, polling stops.
 *
 * @param projectId the project from the route
 */
export function useProjectOnboarding(projectId: string): boolean {
	const queryClient = useQueryClient()
	// Every interval reads the cache, not its own result, so all of them stop once any answer has data.
	const refetchInterval = () =>
		isNewProject(cachedAnswers(queryClient, projectId))
			? firstEventPollIntervalMs
			: false
	const eventNames = useQuery({
		...eventNamesQuery(projectId),
		refetchInterval,
	})
	const metrics = useQuery({ ...metricsQuery(projectId), refetchInterval })
	const recentEventCount = useQuery({
		...recentEventCountQuery(projectId),
		enabled: eventNames.data?.length === 0 && metrics.data?.length === 0,
		refetchInterval,
	})
	return isNewProject({
		eventNames: eventNames.data,
		metrics: metrics.data,
		recentEventCount: recentEventCount.data,
	})
}
