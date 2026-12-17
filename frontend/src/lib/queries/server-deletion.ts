import type { QueryClient } from "@tanstack/react-query"
import { api } from "../api"
import { requireData } from "../api-request"
import { queryKeys } from "./keys"
import type { MinecraftServer } from "./servers"

type DeletionStage = NonNullable<MinecraftServer["deletion_stage"]>

/** The deletion stages in the order the job runs them. */
export const deletionStages: readonly DeletionStage[] = [
	"DRAINING_INGEST",
	"DELETING_EVENTS",
	"DELETING_METRICS",
	"DELETING_SERIES",
]

/** The stage names the deletion progress lists. */
export const deletionStageLabels: Record<DeletionStage, string> = {
	DRAINING_INGEST: "Finishing received data",
	DELETING_EVENTS: "Deleting events",
	DELETING_METRICS: "Deleting metrics",
	DELETING_SERIES: "Deleting metric series",
}

/** How often the server lists are re-read while a deletion runs. */
export const deletionPollIntervalMs = 2000

export type DeletionStageState = {
	stage: DeletionStage
	label: string
	status: "done" | "current" | "pending"
}

/**
 * Whether a server is a tombstone: its deletion is queued, running or finished. Its name stays on the
 * tombstone, and its history is shown under the deleted server's name.
 *
 * @param server the registered server
 */
export function isDeletedServer(server: MinecraftServer): boolean {
	return (
		server.deletion_state === "DELETING" || server.deletion_state === "DELETED"
	)
}

/**
 * The name a deleted server is shown under in breakdowns, filters and tables.
 *
 * @param name the server's name as it was registered
 */
export function deletedServerName(name: string): string {
	return `Deleted server (${name})`
}

/**
 * Every deletion stage with whether it is done, running now or still to run. A finished deletion has
 * every stage done; a queued one has none done.
 *
 * @param server the registered server
 */
export function deletionStageStates(
	server: MinecraftServer
): DeletionStageState[] {
	const currentIndex =
		server.deletion_state === "DELETED"
			? deletionStages.length
			: deletionStages.indexOf(server.deletion_stage ?? deletionStages[0])
	return deletionStages.map((stage, index) => ({
		stage,
		label: deletionStageLabels[stage],
		status:
			index < currentIndex
				? "done"
				: index === currentIndex
					? "current"
					: "pending",
	}))
}

/**
 * The share of the current stage that is finished, from 0 to 1. Null when the stage has no known unit
 * count yet, so the bar is not drawn as if it were complete.
 *
 * @param server the registered server
 */
export function deletionStageFraction(server: MinecraftServer): number | null {
	const totalUnits = server.total_units ?? 0
	if (totalUnits <= 0) {
		return null
	}
	return Math.min(1, (server.completed_units ?? 0) / totalUnits)
}

/**
 * Whether a retry can help: the deletion is still pending and its job last failed. A job that is
 * running cleanly needs no retry.
 *
 * @param server the registered server
 */
export function canRetryDeletion(server: MinecraftServer): boolean {
	return server.deletion_state === "DELETING" && Boolean(server.last_error_code)
}

/**
 * Queues the deletion of a server's events and metrics, or retries a deletion that stopped. The
 * server's name and revision are sent so a stale page cannot delete a server it no longer shows;
 * repeating the request returns the same deletion.
 *
 * @param queryClient reloads the server lists and the server analytics once the request is answered
 * @param projectId the project from the route
 * @param server the server to delete, as the page last read it
 * @param name the name the caller typed to confirm
 */
export async function requestMinecraftServerDeletion(
	queryClient: QueryClient,
	projectId: string,
	server: MinecraftServer,
	name: string
): Promise<MinecraftServer> {
	const serverId = server.id ?? ""
	const deletion = requireData(
		await api.POST(
			"/api/v1/projects/{projectId}/minecraft/servers/{serverId}/deletion",
			{
				params: { path: { projectId, serverId } },
				body: { name, expected_revision: server.revision ?? 0 },
			}
		)
	)
	await invalidateServerDeletionQueries(queryClient, projectId)
	return deletion
}

/**
 * Reloads the server lists and the server analytics, so a deletion's new state reaches every page that
 * shows the server.
 *
 * @param queryClient the client holding the cached queries
 * @param projectId the project whose queries are reloaded
 */
export async function invalidateServerDeletionQueries(
	queryClient: QueryClient,
	projectId: string
): Promise<void> {
	await Promise.all([
		queryClient.invalidateQueries({
			queryKey: queryKeys.minecraftServers(projectId, false),
		}),
		queryClient.invalidateQueries({
			queryKey: queryKeys.minecraftServers(projectId, true),
		}),
		queryClient.invalidateQueries({
			queryKey: ["projects", projectId, "game-analytics"],
		}),
	])
}
