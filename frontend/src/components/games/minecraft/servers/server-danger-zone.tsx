import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useEffect, useState } from "react"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { FormMessage } from "@/components/shared/form-message"
import { SettingsActionRow } from "@/components/shared/settings-row"
import { SectionHeading } from "@/components/games/minecraft/page-kit"
import { SettingsList } from "@/components/shared/settings-section"
import { Button } from "@/components/ui/button"
import { errorMessage } from "@/lib/http/api-error"
import {
	canRetryDeletion,
	deletedServerName,
	deletionPollIntervalMs,
	deletionStageFraction,
	deletionStageStates,
	invalidateServerDeletionQueries,
	requestMinecraftServerDeletion,
} from "@/lib/queries/servers/server-deletion"
import {
	type MinecraftServer,
	minecraftServersQuery,
} from "@/lib/queries/servers/servers"

/** The props of the danger zone: the project, the server, and whether the viewer may change settings. */
export type ServerDangerZoneProps = {
	projectId: string
	server: MinecraftServer
	canEditSettings: boolean
}

/**
 * The server detail's deletion section. An administrator can delete the server's events and metrics;
 * everyone sees the progress while a deletion runs and that it has finished. While a deletion runs,
 * the server lists are re-read so the stages move on the page.
 *
 * @param props the project, the server and whether the viewer may delete it
 */
export function ServerDangerZone({
	projectId,
	server,
	canEditSettings,
}: ServerDangerZoneProps) {
	const queryClient = useQueryClient()
	const [dialogOpen, setDialogOpen] = useState(false)
	const serverName = server.name
	const serverId = server.id
	const deletionState = server.deletion_state

	// The page's server comes from the shared list, so polling that list keeps the stages current.
	useQuery({
		...minecraftServersQuery(projectId, false),
		refetchInterval: (query) =>
			query.state.data?.find((candidate) => candidate.id === serverId)
				?.deletion_state === "DELETING"
				? deletionPollIntervalMs
				: false,
	})

	useEffect(() => {
		if (deletionState === "DELETED") {
			void invalidateServerDeletionQueries(queryClient, projectId)
		}
	}, [deletionState, projectId, queryClient])

	const deletion = useMutation({
		mutationFn: (name: string) =>
			requestMinecraftServerDeletion(queryClient, projectId, server, name),
	})

	if (deletionState === "ACTIVE" && !canEditSettings) {
		return null
	}

	const stages = deletionStageStates(server)
	const fraction = deletionStageFraction(server)

	return (
		<section
			aria-label="Server deletion"
			data-region="server-deletion"
			className="flex flex-col gap-3"
		>
			{deletionState === "ACTIVE" && (
				<>
					<SectionHeading title="Danger zone" />
					<SettingsList>
						<SettingsActionRow
							title={`Delete data for ${serverName}?`}
							description="Delete this server's events and metrics. Player history stays."
						>
							<Button variant="destructive" onClick={() => setDialogOpen(true)}>
								Delete
							</Button>
						</SettingsActionRow>
					</SettingsList>
				</>
			)}
			{deletionState === "DELETING" && (
				<>
					<SectionHeading title="Deleting server data" />
					<ol className="flex flex-col gap-1 text-sm">
						{stages.map((stageState) => (
							<li
								key={stageState.stage}
								data-status={stageState.status}
								className={
									stageState.status === "pending"
										? "text-muted-foreground"
										: undefined
								}
							>
								{stageState.label}
							</li>
						))}
					</ol>
					{fraction !== null && (
						<div
							role="progressbar"
							aria-label="Deletion progress"
							aria-valuemin={0}
							aria-valuemax={100}
							aria-valuenow={Math.round(fraction * 100)}
							className="h-2 w-full max-w-md overflow-hidden rounded bg-muted"
						>
							<div
								className="h-full bg-primary"
								style={{ width: `${fraction * 100}%` }}
							/>
						</div>
					)}
					{canRetryDeletion(server) && (
						<div className="flex flex-col gap-2">
							<p className="text-sm text-destructive">
								Deletion stopped. Retry to continue.
							</p>
							{canEditSettings && (
								<div>
									<Button
										variant="outline"
										disabled={deletion.isPending}
										onClick={() => deletion.mutate(serverName)}
									>
										Retry
									</Button>
								</div>
							)}
						</div>
					)}
				</>
			)}
			{deletionState === "DELETED" && (
				<SectionHeading title="Server data deleted" />
			)}
			{deletion.error && <FormMessage message={errorMessage(deletion.error)} />}

			<ConfirmDialog
				open={dialogOpen}
				onOpenChange={setDialogOpen}
				title={`Delete data for ${serverName}?`}
				description={
					<>
						This permanently deletes the server's events and metrics. Player
						history stays available under {deletedServerName(serverName)}.
					</>
				}
				confirmText={serverName}
				confirmLabel="Delete server data"
				destructive
				onConfirm={() =>
					requestMinecraftServerDeletion(
						queryClient,
						projectId,
						server,
						serverName
					)
				}
			/>
		</section>
	)
}
