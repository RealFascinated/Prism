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

type OrgDangerZoneProps = { orgId: string; orgName: string; isOwner: boolean }

export function OrgDangerZone({ orgId, orgName, isOwner }: OrgDangerZoneProps) {
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const [open, setOpen] = useState(false)

	return (
		<SettingsSection title="Danger zone">
			<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border bg-card px-4 py-3">
				<div className="flex max-w-xl flex-col gap-0.5">
					<span className="font-medium">Delete organisation</span>
					<span className="text-muted-foreground">
						{isOwner
							? "Permanently delete the organisation, its projects and all their events."
							: "Only an owner can delete the organisation."}
					</span>
				</div>
				<Button
					variant="destructive"
					disabled={!isOwner}
					onClick={() => setOpen(true)}
				>
					Delete
				</Button>
			</div>
			<ConfirmDialog
				open={open}
				onOpenChange={setOpen}
				title="Delete this organisation?"
				description="This permanently deletes the organisation, all its projects, API keys and events. It cannot be undone."
				confirmLabel="Delete organisation"
				confirmText={orgName}
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/orgs/{orgId}", {
							params: { path: { orgId } },
						})
					)
					await navigate({ to: "/" })
					await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
					toast.success("Organisation deleted.")
				}}
			/>
		</SettingsSection>
	)
}
