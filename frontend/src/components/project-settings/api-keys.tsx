import { zodResolver } from "@hookform/resolvers/zod"
import { Hint } from "@/components/hint"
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
import { useLocale } from "@/components/locale-provider"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { CopyButton } from "@/components/copy-button"
import { EmptyState } from "@/components/empty-state"
import { SettingsList, SettingsSection } from "@/components/settings-section"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"
import { Textarea } from "@/components/ui/textarea"
import { api } from "@/lib/api"
import { requireOk } from "@/lib/api-request"
import { errorMessage, toApiError } from "@/lib/api-error"
import { formatDate, formatDateTime } from "@/lib/format"
import { apiKeysQuery } from "@/lib/queries/settings"
import { queryKeys } from "@/lib/queries/keys"

type ApiKey = components["schemas"]["ApiKeyResponse"]

const originPattern = /^https?:\/\/[a-z0-9.-]+(:[0-9]{1,5})?$/
const maxOrigins = 20

const kindOptions = [
	{ value: "SECRET", label: "Secret (servers)" },
	{ value: "PUBLIC", label: "Public (browsers)" },
]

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
			<Dialog
				open={createdKey !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setCreatedKey(undefined)
					}
				}}
			>
				<DialogContent>
					<DialogHeader>
						<DialogTitle>Your new API key</DialogTitle>
						<DialogDescription>
							Copy it now. You cannot see it again.
						</DialogDescription>
					</DialogHeader>
					<div className="flex flex-col gap-3">
						<div className="rounded-md border bg-muted/50 p-3 font-mono text-xs break-all select-all">
							{createdKey}
						</div>
						<CopyButton text={createdKey ?? ""} label="Copy key" />
					</div>
					<Alert>
						<AlertTitle>Store it somewhere safe</AlertTitle>
						<AlertDescription>
							If you lose it, revoke it and create a new one.
						</AlertDescription>
					</Alert>
					<DialogFooter>
						<Button onClick={() => setCreatedKey(undefined)}>
							I have copied it
						</Button>
					</DialogFooter>
				</DialogContent>
			</Dialog>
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
	const locale = useLocale()
	const revoked = !!apiKey.revokedAt
	return (
		<li className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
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
				<Hint
					content={apiKey.createdAt && formatDateTime(apiKey.createdAt, locale)}
				>
					<span>Created {formatDate(apiKey.createdAt, locale)}</span>
				</Hint>
				{apiKey.lastUsedAt ? (
					<Hint content={formatDateTime(apiKey.lastUsedAt, locale)}>
						<span>Last used {formatDate(apiKey.lastUsedAt, locale)}</span>
					</Hint>
				) : (
					<span>Never used</span>
				)}
			</div>
			{canRevoke && !revoked && (
				<Button variant="outline" size="sm" onClick={onRevoke}>
					Revoke
				</Button>
			)}
		</li>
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
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					form.reset()
					mutation.reset()
				}
				onOpenChange(next)
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Create API key</DialogTitle>
					<DialogDescription>
						Use a secret key on servers. Use a public key in browsers.
					</DialogDescription>
				</DialogHeader>
				<form
					noValidate
					onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
				>
					<FieldGroup>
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
									<Select
										items={kindOptions}
										value={field.value}
										onValueChange={(next) => next && field.onChange(next)}
									>
										<SelectTrigger id="key-kind" className="w-full">
											<SelectValue />
										</SelectTrigger>
										<SelectContent>
											{kindOptions.map((option) => (
												<SelectItem key={option.value} value={option.value}>
													{option.label}
												</SelectItem>
											))}
										</SelectContent>
									</Select>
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
									One per line, like https://example.com. No paths. Up to{" "}
									{maxOrigins}.
								</FieldDescription>
								<FieldError errors={[errors.origins]} />
							</Field>
						)}
						{mutation.error && (
							<p role="alert" className="text-sm text-destructive">
								{errorMessage(mutation.error)}
							</p>
						)}
					</FieldGroup>
					<DialogFooter className="mt-4">
						<Button type="submit" disabled={mutation.isPending}>
							{mutation.isPending ? "Creating…" : "Create key"}
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	)
}
