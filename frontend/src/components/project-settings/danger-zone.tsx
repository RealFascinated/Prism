import { useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { useState } from "react"
import { toast } from "sonner"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { SettingsSection } from "@/components/settings-section"
import { Button } from "@/components/ui/button"
import { api } from "@/lib/api"
import { requireOk } from "@/lib/api-request"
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

	return (
		<SettingsSection title="Danger zone">
			<div className="flex flex-col divide-y overflow-hidden rounded-lg border bg-card">
				<div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
					<div className="flex max-w-xl flex-col gap-0.5">
						<span className="font-medium">
							{archived ? "Unarchive project" : "Archive project"}
						</span>
						<span className="text-muted-foreground">
							{archived
								? "Start accepting events again and allow changes."
								: "Stop accepting events and make the project read-only. You can unarchive it later."}
						</span>
					</div>
					<Button
						variant="outline"
						disabled={!canEdit}
						onClick={() => setArchiveOpen(true)}
					>
						{archived ? "Unarchive" : "Archive"}
					</Button>
				</div>
				<div className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
					<div className="flex max-w-xl flex-col gap-0.5">
						<span className="font-medium">Delete project</span>
						<span className="text-muted-foreground">
							{archived
								? "Permanently delete the project and all its events."
								: "Archive the project first to delete it."}
						</span>
					</div>
					<Button
						variant="destructive"
						disabled={!canEdit || !archived}
						onClick={() => setDeleteOpen(true)}
					>
						Delete
					</Button>
				</div>
			</div>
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
		</SettingsSection>
	)
}
