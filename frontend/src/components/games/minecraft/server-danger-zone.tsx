import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query"
import { useEffect, useState } from "react"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { errorMessage } from "@/lib/api-error"
import {
	canRetryDeletion,
	deletedServerName,
	deletionPollIntervalMs,
	deletionStageFraction,
	deletionStageStates,
	invalidateServerDeletionQueries,
	requestMinecraftServerDeletion,
} from "@/lib/queries/server-deletion"
import {
	type MinecraftServer,
	minecraftServersQuery,
} from "@/lib/queries/servers"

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
	const [typedName, setTypedName] = useState("")
	const serverName = server.name ?? ""
	const serverId = server.id ?? ""
	const deletionState = server.deletion_state ?? "ACTIVE"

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
		onSuccess: () => {
			setDialogOpen(false)
			setTypedName("")
		},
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
					<h2 className="text-base font-semibold">Delete server data</h2>
					<div>
						<Button variant="destructive" onClick={() => setDialogOpen(true)}>
							Delete server data
						</Button>
					</div>
				</>
			)}
			{deletionState === "DELETING" && (
				<>
					<h2 className="text-base font-semibold">Deleting server data</h2>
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
				<h2 className="text-base font-semibold">Server data deleted</h2>
			)}
			{deletion.error && (
				<p role="alert" className="text-sm text-destructive">
					{errorMessage(deletion.error)}
				</p>
			)}

			<Dialog
				open={dialogOpen}
				onOpenChange={(open) => {
					setDialogOpen(open)
					if (!open) {
						setTypedName("")
					}
				}}
			>
				<DialogContent>
					<DialogHeader>
						<DialogTitle>Delete server data</DialogTitle>
					</DialogHeader>
					<form
						className="flex flex-col gap-4"
						onSubmit={(event) => {
							event.preventDefault()
							deletion.mutate(typedName)
						}}
					>
						<div className="flex flex-col gap-2 text-sm">
							<p>This server's events and server metrics will be deleted.</p>
							<p>
								Player counts, sessions, profiles, retention and first-entry
								details stay available under {deletedServerName(serverName)}.
							</p>
						</div>
						<div className="flex flex-col gap-2">
							<Label htmlFor="server-delete-name">
								Type {serverName} to confirm
							</Label>
							<Input
								id="server-delete-name"
								autoComplete="off"
								value={typedName}
								onChange={(event) => setTypedName(event.target.value)}
							/>
						</div>
						<DialogFooter>
							<Button
								type="button"
								variant="outline"
								onClick={() => setDialogOpen(false)}
							>
								Cancel
							</Button>
							<Button
								type="submit"
								variant="destructive"
								disabled={
									serverName === "" ||
									typedName !== serverName ||
									deletion.isPending
								}
							>
								Delete server data
							</Button>
						</DialogFooter>
					</form>
				</DialogContent>
			</Dialog>
		</section>
	)
}
