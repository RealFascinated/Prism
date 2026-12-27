import { useState } from "react"
import { CreateApiKeyDialog } from "@/components/project/create-api-key-dialog"
import { SecretRevealDialog } from "@/components/shared/secret-reveal-dialog"
import type { Project } from "@/lib/project/entities"
import { projectIsAdmin } from "@/lib/project/entities"

/**
 * The create-key state a project page needs: whether this user may create a key (admins only, and
 * not on an archived project), the dialog's open flag and the key made in this visit.
 *
 * @param project the project the page shows, undefined while it loads
 */
export function useApiKeyCreation(project: Project | undefined) {
	const [createOpen, setCreateOpen] = useState(false)
	const [apiKey, setApiKey] = useState<string>()
	const archived = !!project?.archivedAt
	const canCreateKey =
		project !== undefined && projectIsAdmin(project) && !archived
	return {
		archived,
		canCreateKey,
		createOpen,
		setCreateOpen,
		apiKey,
		setApiKey,
	}
}

type ApiKeyCreationProps = {
	projectId: string
	open: boolean
	onOpenChange: (open: boolean) => void
	defaultName: string
	/** Receives the new key once it is created, so the page can use it in its snippets. */
	onCreated: (key: string) => void
}

/**
 * The create-key dialog for a project and the one-time reveal of the key it makes.
 *
 * @param props.projectId the project the key belongs to
 * @param props.open whether the create dialog is open
 * @param props.onOpenChange opens or closes the create dialog
 * @param props.defaultName the name pre-filled in the create dialog
 * @param props.onCreated receives the new key
 */
export function ApiKeyCreation({
	projectId,
	open,
	onOpenChange,
	defaultName,
	onCreated,
}: ApiKeyCreationProps) {
	const [createdKey, setCreatedKey] = useState<string>()
	return (
		<>
			<CreateApiKeyDialog
				projectId={projectId}
				open={open}
				onOpenChange={onOpenChange}
				onCreated={(key) => {
					setCreatedKey(key)
					onCreated(key)
				}}
				defaultName={defaultName}
				defaultKind="SECRET"
			/>
			<SecretRevealDialog
				title="Your new API key"
				secret={createdKey}
				copyLabel="Copy key"
				onClose={() => setCreatedKey(undefined)}
			/>
		</>
	)
}
