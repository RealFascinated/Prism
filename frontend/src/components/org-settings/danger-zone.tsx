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

type OrgDangerZoneProps = { orgId: string; orgName: string; isOwner: boolean }

export function OrgDangerZone({ orgId, orgName, isOwner }: OrgDangerZoneProps) {
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const [open, setOpen] = useState(false)

	return (
		<SettingsSection title="Danger zone">
			<SettingsList>
				<SettingsActionRow
					title="Delete organisation"
					description={
						isOwner
							? "Permanently delete the organisation, its projects and all their events."
							: "Only an owner can delete the organisation."
					}
				>
					<Button
						variant="destructive"
						disabled={!isOwner}
						onClick={() => setOpen(true)}
					>
						Delete
					</Button>
				</SettingsActionRow>
			</SettingsList>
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
