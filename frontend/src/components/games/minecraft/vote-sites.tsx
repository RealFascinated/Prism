import { useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { GameQueryState } from "@/components/game-query-state"
import { Button } from "@/components/ui/button"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { isListedVoteSite } from "@/lib/vote-site-form"
import {
	minecraftServersQuery,
	type MinecraftServer,
} from "@/lib/queries/servers"
import { minecraftVoteSitesQuery } from "@/lib/queries/vote-sites"
import { VoteSiteDialog, VoteSiteRemoveDialog } from "./vote-site-dialog"
import { ChartPanel, TablePanel, panelTableClassName } from "./page-kit"
import { allServers, serverOptionsOf } from "./server-select"

type VoteSitesSectionProps = {
	projectId: string
	/** Whether the viewer may add, edit and remove vote sites. */
	canEdit: boolean
}

/** The dialog open in the section: adding a site, or editing one by ID. */
type VoteSiteDialogTarget = { kind: "add" } | { kind: "edit"; siteId: string }

/**
 * The server options a vote site can pick as its reporter: only active servers, since archived ones
 * cannot receive votes.
 *
 * @param activeServers the project's active servers
 */
function reporterOptionsOf(
	activeServers: readonly MinecraftServer[]
): Record<string, string> {
	return Object.fromEntries(
		Object.entries(serverOptionsOf(activeServers)).filter(
			([serverId]) => serverId !== allServers
		)
	)
}

/**
 * The vote sites list on the Votes page: each configured vote service, the server that receives
 * its votes and whether it is on. With no sites yet it explains that votes add a site
 * automatically and shows the Add vote site action. Viewers who cannot change settings see the
 * list only.
 *
 * @param props the project and whether the viewer may change it
 */
export function VoteSitesSection({
	projectId,
	canEdit,
}: VoteSitesSectionProps) {
	const sitesQuery = useQuery(minecraftVoteSitesQuery(projectId))
	const activeServers = useQuery(minecraftServersQuery(projectId, false))
	const archivedServers = useQuery(minecraftServersQuery(projectId, true))
	const [dialogTarget, setDialogTarget] = useState<VoteSiteDialogTarget | null>(
		null
	)
	const [removingId, setRemovingId] = useState<string | null>(null)

	const listedSites = (sitesQuery.data ?? []).filter(isListedVoteSite)
	const serverNames = serverOptionsOf([
		...(activeServers.data ?? []),
		...(archivedServers.data ?? []),
	])
	const reporterOptions = reporterOptionsOf(activeServers.data ?? [])
	const editedSite =
		dialogTarget?.kind === "edit"
			? listedSites.find((site) => site.id === dialogTarget.siteId)
			: undefined
	const removingSite = listedSites.find((site) => site.id === removingId)
	const dialogs = (
		<>
			{dialogTarget?.kind === "add" && (
				<VoteSiteDialog
					key="add"
					projectId={projectId}
					reporterOptions={reporterOptions}
					onOpenChange={(open) => {
						if (!open) {
							setDialogTarget(null)
						}
					}}
				/>
			)}
			{editedSite !== undefined && (
				<VoteSiteDialog
					key={editedSite.id}
					projectId={projectId}
					site={editedSite}
					reporterOptions={reporterOptions}
					onOpenChange={(open) => {
						if (!open) {
							setDialogTarget(null)
						}
					}}
				/>
			)}
			{removingSite !== undefined && (
				<VoteSiteRemoveDialog
					key={removingSite.id}
					projectId={projectId}
					site={removingSite}
					onOpenChange={(open) => {
						if (!open) {
							setRemovingId(null)
						}
					}}
				/>
			)}
		</>
	)

	if (sitesQuery.isSuccess && listedSites.length === 0) {
		return (
			<>
				<ChartPanel size="main">
					<div className="flex h-full flex-col items-center justify-center gap-4 text-center">
						<p className="text-muted-foreground">
							No vote sites yet. A site is added automatically the first time a
							vote for it arrives.
						</p>
						{canEdit && (
							<Button onClick={() => setDialogTarget({ kind: "add" })}>
								Add vote site
							</Button>
						)}
					</div>
				</ChartPanel>
				{dialogs}
			</>
		)
	}

	return (
		<>
			<TablePanel
				title="Vote sites"
				action={
					canEdit ? (
						<Button
							size="sm"
							disabled={!sitesQuery.isSuccess}
							onClick={() => setDialogTarget({ kind: "add" })}
						>
							Add vote site
						</Button>
					) : undefined
				}
			>
				<GameQueryState
					layout="table"
					pending={sitesQuery.isPending}
					error={sitesQuery.error}
					onRetry={() => void sitesQuery.refetch()}
					empty={sitesQuery.isSuccess && listedSites.length === 0}
					emptyMessage="No vote sites yet. Votes add a site automatically."
				>
					<Table className={panelTableClassName}>
						<TableHeader>
							<TableRow>
								<TableHead>Name</TableHead>
								<TableHead>Service name</TableHead>
								<TableHead>Reporter</TableHead>
								<TableHead>Status</TableHead>
								{canEdit && (
									<TableHead>
										<span className="sr-only">Actions</span>
									</TableHead>
								)}
							</TableRow>
						</TableHeader>
						<TableBody>
							{listedSites.map((site) => (
								<TableRow key={site.id}>
									<TableCell className="font-medium">
										{site.name || site.site}
									</TableCell>
									<TableCell>{site.site}</TableCell>
									<TableCell>{serverNames[site.reporter_id] ?? "–"}</TableCell>
									<TableCell>{site.enabled ? "Enabled" : "Disabled"}</TableCell>
									{canEdit && (
										<TableCell className="w-0 text-right whitespace-nowrap">
											<Button
												variant="ghost"
												size="sm"
												onClick={() =>
													setDialogTarget({ kind: "edit", siteId: site.id })
												}
											>
												Edit
											</Button>
											<Button
												variant="ghost"
												size="sm"
												onClick={() => setRemovingId(site.id)}
											>
												Remove
											</Button>
										</TableCell>
									)}
								</TableRow>
							))}
						</TableBody>
					</Table>
				</GameQueryState>
			</TablePanel>
			{dialogs}
		</>
	)
}
