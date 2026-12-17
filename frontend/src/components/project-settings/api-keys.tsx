import { zodResolver } from "@hookform/resolvers/zod"
import { OptionSelect } from "@/components/option-select"
import { FormDialog } from "@/components/form-dialog"
import {
	useMutation,
	useQueryClient,
	useSuspenseQuery,
} from "@tanstack/react-query"
import { useState } from "react"
import { Controller, useForm } from "react-hook-form"
import { toast } from "sonner"
import { z } from "zod"
import type { components } from "@/api/schema"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { SecretRevealDialog } from "@/components/secret-reveal-dialog"
import { EmptyState } from "@/components/empty-state"
import { SettingsList, SettingsSection } from "@/components/settings-section"
import { SettingsRow } from "@/components/settings-row"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { api } from "@/lib/api"
import { requireOk } from "@/lib/api-request"
import { toApiError } from "@/lib/api-error"
import { apiKeysQuery } from "@/lib/queries/settings"
import { queryKeys } from "@/lib/queries/keys"
import { Timestamp } from "@/components/timestamp"

type ApiKey = components["schemas"]["ApiKeyResponse"]

const originPattern = /^https?:\/\/[a-z0-9.-]+(:[0-9]{1,5})?$/
const maxOrigins = 20

const kindOptions = {
	SECRET: "Secret (servers)",
	PUBLIC: "Public (browsers)",
}

const schema = z
	.object({
		name: z
			.string()
			.trim()
			.min(1, "Enter a name.")
			.max(100, "Use at most 100 characters."),
		kind: z.enum(["SECRET", "PUBLIC"]),
		origins: z.string(),
	})
	.superRefine((values, context) => {
		if (values.kind !== "PUBLIC") {
			return
		}
		const origins = parseOrigins(values.origins)
		if (origins.length === 0) {
			context.addIssue({
				code: "custom",
				path: ["origins"],
				message: "Add at least one origin.",
			})
			return
		}
		if (origins.length > maxOrigins) {
			context.addIssue({
				code: "custom",
				path: ["origins"],
				message: `Use at most ${maxOrigins} origins.`,
			})
			return
		}
		const invalid = origins.find(
			(origin) => origin.length > 255 || !originPattern.test(origin)
		)
		if (invalid) {
			context.addIssue({
				code: "custom",
				path: ["origins"],
				message: `"${invalid}" is not valid. Use an origin like https://example.com, lowercase and without a path.`,
			})
		}
	})
type Values = z.infer<typeof schema>

function parseOrigins(text: string) {
	return [
		...new Set(
			text
				.split(/[\s,]+/)
				.map((origin) => origin.trim())
				.filter(Boolean)
		),
	]
}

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
						Create key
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
			<CreateKeyDialog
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
				onOpenChange={(open) => {
					if (!open) {
						setRevoking(undefined)
					}
				}}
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
				{apiKey.kind === "PUBLIC" && apiKey.allowedOrigins && (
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

type CreateKeyDialogProps = {
	projectId: string
	open: boolean
	onOpenChange: (open: boolean) => void
	onCreated: (key: string) => void
}

function CreateKeyDialog({
	projectId,
	open,
	onOpenChange,
	onCreated,
}: CreateKeyDialogProps) {
	const queryClient = useQueryClient()
	const form = useForm<Values>({
		resolver: zodResolver(schema),
		defaultValues: { name: "", kind: "SECRET", origins: "" },
	})
	const kind = form.watch("kind")
	const { errors } = form.formState

	const mutation = useMutation({
		mutationFn: async (values: Values) => {
			const { data, error, response } = await api.POST(
				"/api/v1/projects/{projectId}/api-keys",
				{
					params: { path: { projectId } },
					body: {
						name: values.name,
						kind: values.kind,
						allowedOrigins:
							values.kind === "PUBLIC" ? parseOrigins(values.origins) : [],
					},
				}
			)
			if (!data) {
				throw toApiError(error, response)
			}
			return data
		},
		onSuccess: async (created) => {
			await queryClient.invalidateQueries({
				queryKey: queryKeys.apiKeys(projectId),
			})
			form.reset()
			onOpenChange(false)
			onCreated(created.key ?? "")
		},
	})

	return (
		<FormDialog
			open={open}
			onOpenChange={onOpenChange}
			onClose={() => {
				form.reset()
				mutation.reset()
			}}
			title="Create API key"
			description="Use a secret key on servers. Use a public key in browsers."
			onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
			error={mutation.error}
			pending={mutation.isPending}
			submitLabel="Create key"
			pendingLabel="Creating…"
		>
			<Field data-invalid={!!errors.name}>
				<FieldLabel htmlFor="key-name">Name</FieldLabel>
				<Input
					id="key-name"
					autoComplete="off"
					placeholder="Production backend"
					aria-invalid={!!errors.name}
					{...form.register("name")}
				/>
				<FieldError errors={[errors.name]} />
			</Field>
			<Field>
				<FieldLabel htmlFor="key-kind">Type</FieldLabel>
				<Controller
					control={form.control}
					name="kind"
					render={({ field }) => (
						<OptionSelect
							id="key-kind"
							className="w-full"
							value={field.value}
							options={kindOptions}
							onValueChange={field.onChange}
						/>
					)}
				/>
			</Field>
			{kind === "PUBLIC" && (
				<Field data-invalid={!!errors.origins}>
					<FieldLabel htmlFor="key-origins">Allowed origins</FieldLabel>
					<Textarea
						id="key-origins"
						rows={3}
						placeholder="https://example.com"
						aria-invalid={!!errors.origins}
						{...form.register("origins")}
					/>
					<FieldDescription>
						One per line, like https://example.com. No paths. Up to {maxOrigins}
						.
					</FieldDescription>
					<FieldError errors={[errors.origins]} />
				</Field>
			)}
		</FormDialog>
	)
}
