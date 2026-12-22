import { useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { GameQueryState } from "@/components/game-query-state"
import { ResponsiveTable } from "@/components/responsive-table"
import { StatusBadge } from "@/components/status-badge"
import { Button } from "@/components/ui/button"
import {
	DropdownMenuItem,
	DropdownMenuSeparator,
} from "@/components/ui/dropdown-menu"
import { isListedVoteSite, type ListedVoteSite } from "@/lib/vote-site-form"
import {
	minecraftServersQuery,
	type MinecraftServer,
} from "@/lib/queries/servers"
import { minecraftVoteSitesQuery } from "@/lib/queries/vote-sites"
import { VoteSiteDialog, VoteSiteRemoveDialog } from "./vote-site-dialog"
import { TablePanel, panelTableClassName } from "./page-kit"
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

	const voteMenuProps = canEdit
		? {
				actions: (site: ListedVoteSite) => (
					<>
						<DropdownMenuItem
							onClick={() => setDialogTarget({ kind: "edit", siteId: site.id })}
						>
							Edit
						</DropdownMenuItem>
						<DropdownMenuSeparator />
						<DropdownMenuItem
							variant="destructive"
							onClick={() => setRemovingId(site.id)}
						>
							Remove
						</DropdownMenuItem>
					</>
				),
				actionsLabel: (site: ListedVoteSite) =>
					`Actions for ${site.name || site.site}`,
			}
		: {}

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
					<ResponsiveTable
						embedded
						tableClassName={panelTableClassName}
						caption="Vote sites that report votes to this project"
						rows={listedSites}
						rowKey={(site) => site.id}
						columns={[
							{
								key: "name",
								header: "Name",
								primary: true,
								className: "font-medium",
								cell: (site) => site.name || site.site,
							},
							{
								key: "service",
								header: "Service name",
								cell: (site) => site.site,
							},
							{
								key: "reporter",
								header: "Reporter",
								cell: (site) => serverNames[site.reporter_id] ?? "–",
							},
							{
								key: "status",
								header: "Status",
								cell: (site) => (
									<StatusBadge tone={site.enabled ? "success" : "neutral"}>
										{site.enabled ? "Enabled" : "Disabled"}
									</StatusBadge>
								),
							},
						]}
						{...voteMenuProps}
					/>
				</GameQueryState>
			</TablePanel>
			{dialogs}
		</>
	)
}
