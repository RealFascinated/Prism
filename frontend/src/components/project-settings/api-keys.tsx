import { useQueryClient, useSuspenseQuery } from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import type { components } from "@/api/schema"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { CreateApiKeyDialog } from "@/components/project/create-api-key-dialog"
import { SecretRevealDialog } from "@/components/shared/secret-reveal-dialog"
import { EmptyState } from "@/components/shared/empty-state"
import {
	SettingsList,
	SettingsSection,
} from "@/components/shared/settings-section"
import { SettingsRow } from "@/components/shared/settings-row"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { api } from "@/lib/http/api"
import { requireOk } from "@/lib/http/api-request"
import { apiKeysQuery } from "@/lib/queries/workspace/settings"
import { queryKeys } from "@/lib/queries/keys"
import { Timestamp } from "@/components/shared/timestamp"

type ApiKey = components["schemas"]["ApiKeyResponse"]

type ApiKeysSectionProps = { projectId: string; canEdit: boolean }

export function ApiKeysSection({ projectId, canEdit }: ApiKeysSectionProps) {
	const keys = useSuspenseQuery(apiKeysQuery(projectId))
	const [createOpen, setCreateOpen] = useState(false)
	const [createdKey, setCreatedKey] = useState<string>()
	const [revoking, setRevoking] = useState<ApiKey>()
	const queryClient = useQueryClient()

	return (
		<SettingsSection
			title="API keys"
			description="Keys let your apps send events to this project."
			action={
				canEdit && (
					<Button size="sm" onClick={() => setCreateOpen(true)}>
						Create API key
					</Button>
				)
			}
		>
			{keys.data.length === 0 && (
				<EmptyState
					title="No API keys yet"
					description="Create a key to start sending events."
				/>
			)}
			{keys.data.length > 0 && (
				<SettingsList>
					{keys.data.map((key) => (
						<ApiKeyRow
							key={key.id}
							apiKey={key}
							canRevoke={canEdit}
							onRevoke={() => setRevoking(key)}
						/>
					))}
				</SettingsList>
			)}
			<CreateApiKeyDialog
				projectId={projectId}
				open={createOpen}
				onOpenChange={setCreateOpen}
				onCreated={setCreatedKey}
			/>
			<SecretRevealDialog
				title="Your new API key"
				secret={createdKey}
				copyLabel="Copy key"
				onClose={() => setCreatedKey(undefined)}
			/>
			<ConfirmDialog
				open={revoking !== undefined}
				onOpenChange={() => setRevoking(undefined)}
				title="Revoke this key?"
				description={`Apps using "${revoking?.name}" stop being able to send events right away. This cannot be undone.`}
				confirmLabel="Revoke key"
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/projects/{projectId}/api-keys/{keyId}", {
							params: { path: { projectId, keyId: revoking?.id ?? "" } },
						})
					)
					await queryClient.invalidateQueries({
						queryKey: queryKeys.apiKeys(projectId),
					})
					toast.success("Key revoked.")
				}}
			/>
		</SettingsSection>
	)
}

type ApiKeyRowProps = {
	apiKey: ApiKey
	canRevoke: boolean
	onRevoke: () => void
}

function ApiKeyRow({ apiKey, canRevoke, onRevoke }: ApiKeyRowProps) {
	const revoked = !!apiKey.revokedAt
	return (
		<SettingsRow>
			<div className="flex min-w-0 flex-1 flex-col gap-1">
				<div className="flex flex-wrap items-center gap-2">
					<span
						className={
							revoked ? "font-medium text-muted-foreground" : "font-medium"
						}
					>
						{apiKey.name}
					</span>
					<Badge variant={apiKey.kind === "SECRET" ? "secondary" : "outline"}>
						{apiKey.kind === "SECRET" ? "Secret" : "Public"}
					</Badge>
					{revoked && <Badge variant="destructive">Revoked</Badge>}
				</div>
				<span className="text-xs text-muted-foreground">
					{apiKey.keyPrefix}…
				</span>
				{apiKey.kind === "PUBLIC" && (
					<span className="text-xs break-all text-muted-foreground">
						Origins: {apiKey.allowedOrigins.join(", ")}
					</span>
				)}
			</div>
			<div className="flex flex-col gap-0.5 text-xs text-muted-foreground sm:text-right">
				{apiKey.createdAt && (
					<span>
						Created <Timestamp value={apiKey.createdAt} />
					</span>
				)}
				{apiKey.lastUsedAt ? (
					<span>
						Last used <Timestamp value={apiKey.lastUsedAt} />
					</span>
				) : (
					<span>Never used</span>
				)}
			</div>
			{canRevoke && !revoked && (
				<Button variant="outline" size="sm" onClick={onRevoke}>
					Revoke
				</Button>
			)}
		</SettingsRow>
	)
}
