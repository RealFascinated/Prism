import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useRouter } from "@tanstack/react-router"
import { useState } from "react"
import { toast } from "sonner"
import { FormDialog } from "@/components/shared/form-dialog"
import { Field, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { ApiError } from "@/lib/http/api-error"
import {
	type MinecraftServer,
	renameMinecraftServer,
} from "@/lib/queries/servers/servers"

export function ServerRenameDialog({
	projectId,
	server,
	onClose,
}: {
	projectId: string
	server: MinecraftServer
	onClose: () => void
}) {
	const queryClient = useQueryClient()
	const router = useRouter()
	const [draft, setDraft] = useState(server.name)
	const name = draft.trim()
	const rename = useMutation({
		mutationFn: () =>
			renameMinecraftServer(queryClient, projectId, server, name),
		onSuccess: () => {
			void router.invalidate({
				filter: (match) =>
					match.routeId === "/_app/$orgSlug/$projectSlug/servers/$serverId",
			})
			toast.success("Server renamed.")
			onClose()
		},
		onError: (error) => {
			if (error instanceof ApiError && error.code === "version_conflict") {
				toast.error(
					"This server changed. Open Rename again to review the latest name."
				)
				onClose()
			}
		},
	})
	const disabled = !name || name === server.name

	return (
		<FormDialog
			open
			onOpenChange={(open) => {
				if (!open && !rename.isPending) {
					onClose()
				}
			}}
			title="Rename server"
			description="Prism will use this name even if the name in the plugin configuration changes."
			onSubmit={() => {
				if (!disabled && !rename.isPending) {
					rename.mutate()
				}
			}}
			pending={rename.isPending}
			error={rename.error}
			submitDisabled={disabled}
			submitLabel="Rename"
			pendingLabel="Renaming…"
		>
			<Field>
				<FieldLabel htmlFor="server-name">Server name</FieldLabel>
				<Input
					id="server-name"
					autoFocus
					autoComplete="off"
					maxLength={64}
					value={draft}
					disabled={rename.isPending}
					onChange={(event) => setDraft(event.target.value)}
				/>
			</Field>
		</FormDialog>
	)
}
