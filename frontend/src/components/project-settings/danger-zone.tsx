import { useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { useState } from "react"
import { toast } from "sonner"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { SettingsActionRow } from "@/components/shared/settings-row"
import {
	SettingsList,
	SettingsSection,
} from "@/components/shared/settings-section"
import { Button } from "@/components/ui/button"
import { api } from "@/lib/http/api"
import { requireOk } from "@/lib/http/api-request"
import { queryKeys } from "@/lib/queries/keys"

type DangerZoneProps = {
	orgSlug: string
	projectId: string
	projectName: string
	archived: boolean
	canEdit: boolean
}

export function DangerZone({
	orgSlug,
	projectId,
	projectName,
	archived,
	canEdit,
}: DangerZoneProps) {
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const [archiveOpen, setArchiveOpen] = useState(false)
	const [deleteOpen, setDeleteOpen] = useState(false)
	const [deleteDataOpen, setDeleteDataOpen] = useState(false)

	return (
		<SettingsSection title="Danger zone">
			<SettingsList>
				<SettingsActionRow
					title={archived ? "Unarchive project" : "Archive project"}
					description={
						archived
							? "Start accepting events again and allow changes."
							: "Stop accepting events and make the project read-only. You can unarchive it later."
					}
				>
					<Button
						variant="outline"
						disabled={!canEdit}
						onClick={() => setArchiveOpen(true)}
					>
						{archived ? "Unarchive" : "Archive"}
					</Button>
				</SettingsActionRow>
				<SettingsActionRow
					title="Delete project"
					description={
						archived
							? "Permanently delete the project and all its events."
							: "Archive the project first to delete it."
					}
				>
					<Button
						variant="destructive"
						disabled={!canEdit || !archived}
						onClick={() => setDeleteOpen(true)}
					>
						Delete
					</Button>
				</SettingsActionRow>
				<SettingsActionRow
					title="Delete all data"
					description="Remove all events, metrics, sessions and stats. Settings, dashboards, API keys, servers, vote sites and domains are kept."
				>
					<Button
						variant="destructive"
						disabled={!canEdit}
						onClick={() => setDeleteDataOpen(true)}
					>
						Delete data
					</Button>
				</SettingsActionRow>
			</SettingsList>
			<ConfirmDialog
				open={archiveOpen}
				onOpenChange={setArchiveOpen}
				title={archived ? "Unarchive this project?" : "Archive this project?"}
				description={
					archived
						? "The project accepts events again and can be changed."
						: "The project stops accepting events and becomes read-only. Existing data stays."
				}
				confirmLabel={archived ? "Unarchive" : "Archive"}
				onConfirm={async () => {
					requireOk(
						await api.POST(
							archived
								? "/api/v1/projects/{projectId}/unarchive"
								: "/api/v1/projects/{projectId}/archive",
							{ params: { path: { projectId } } }
						)
					)
					await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
					toast.success(archived ? "Project unarchived." : "Project archived.")
				}}
			/>
			<ConfirmDialog
				open={deleteOpen}
				onOpenChange={setDeleteOpen}
				title="Delete this project?"
				description="This permanently deletes the project, its API keys and all its events. It cannot be undone."
				confirmLabel="Delete project"
				confirmText={projectName}
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/projects/{projectId}", {
							params: { path: { projectId } },
						})
					)
					await navigate({ to: "/$orgSlug", params: { orgSlug } })
					await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
					toast.success("Project deleted.")
				}}
			/>
			<ConfirmDialog
				open={deleteDataOpen}
				onOpenChange={setDeleteDataOpen}
				title="Delete all data in this project?"
				description="This removes all events, metrics, sessions and stats. Settings, dashboards, API keys, servers, vote sites and domains are kept. It cannot be undone."
				confirmLabel="Delete all data"
				confirmText={projectName}
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/projects/{projectId}/data", {
							params: { path: { projectId } },
						})
					)
					await queryClient.invalidateQueries({
						queryKey: queryKeys.project(projectId),
					})
					toast.success("Data deletion has started.")
				}}
			/>
		</SettingsSection>
	)
}
