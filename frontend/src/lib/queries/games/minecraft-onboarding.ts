import { useQuery } from "@tanstack/react-query"
import { eventNamesQuery } from "@/lib/queries/events"
import { minecraftServersQuery } from "@/lib/queries/servers/servers"

/** How often a project with no server re-checks for the first one to register. */
const firstServerPollIntervalMs = 10_000

/** The answers the onboarding check reads; undefined while a list is still loading. */
type OnboardingAnswers = {
	activeServers: readonly unknown[] | undefined
	archivedServers: readonly unknown[] | undefined
	eventNames: readonly unknown[] | undefined
}

/**
 * A project is new when it has no server, active or archived, and no event name yet. A list that
 * is still loading counts as unknown, so a project is never called new before every answer is in.
 *
 * @param answers the server lists and event names, each undefined until it loads
 */
export function isNewMinecraftProject(answers: OnboardingAnswers): boolean {
	return (
		answers.activeServers !== undefined &&
		answers.archivedServers !== undefined &&
		answers.eventNames !== undefined &&
		answers.activeServers.length === 0 &&
		answers.archivedServers.length === 0 &&
		answers.eventNames.length === 0
	)
}

/**
 * Whether a Minecraft project is new, and whether its first server has registered. The active
 * server list re-checks every few seconds until a server appears, then stops.
 *
 * @param projectId the project from the route
 */
export function useMinecraftOnboarding(projectId: string): {
	isNew: boolean
	hasServer: boolean
} {
	const activeServers = useQuery({
		...minecraftServersQuery(projectId, false),
		refetchInterval: (query) =>
			(query.state.data?.length ?? 0) > 0 ? false : firstServerPollIntervalMs,
	})
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const eventNames = useQuery(eventNamesQuery(projectId))
	return {
		isNew: isNewMinecraftProject({
			activeServers: activeServers.data,
			archivedServers: archivedServers.data,
			eventNames: eventNames.data,
		}),
		hasServer: (activeServers.data?.length ?? 0) > 0,
	}
}
