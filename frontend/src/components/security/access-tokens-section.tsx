import {
	useMutation,
	useQueries,
	useQueryClient,
	useSuspenseQuery,
} from "@tanstack/react-query"
import { getRouteApi } from "@tanstack/react-router"
import { useState } from "react"
import { toast } from "sonner"
import type { components } from "@/api/schema"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { CopyButton } from "@/components/copy-button"
import { EmptyState } from "@/components/empty-state"
import { Hint } from "@/components/hint"
import { useLocale } from "@/components/locale-provider"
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
import { Field, FieldGroup, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"
import { Switch } from "@/components/ui/switch"
import {
	displayScopes,
	expiryDays,
	expiryOptions,
	mcpAddCommand,
	scopeLabel,
	selectedScopes,
	type ExpiryValue,
} from "@/lib/access-tokens"
import { api } from "@/lib/api"
import { errorMessage } from "@/lib/api-error"
import { requireData, requireOk } from "@/lib/api-request"
import { formatDate, formatDateTime } from "@/lib/format"
import { queryKeys } from "@/lib/queries/keys"
import { orgsQuery, projectsQuery } from "@/lib/queries/orgs"
import { accessTokensQuery } from "@/lib/queries/settings"

type AccessToken = components["schemas"]["AccessTokenResponse"]
type CreatedToken = { token: string }

const rootRoute = getRouteApi("__root__")

export function AccessTokensSection() {
	const tokens = useSuspenseQuery(accessTokensQuery)
	const queryClient = useQueryClient()
	const [createOpen, setCreateOpen] = useState(false)
	const [created, setCreated] = useState<CreatedToken>()
	const [revoking, setRevoking] = useState<AccessToken>()

	return (
		<SettingsSection
			title="Access tokens"
			description="Tokens let tools like Claude Code use your dashboards."
			action={
				<Button size="sm" onClick={() => setCreateOpen(true)}>
					Create token
				</Button>
			}
		>
			{tokens.data.length === 0 && (
				<EmptyState
					title="No access tokens yet"
					description="Create a token to connect a tool."
				/>
			)}
			{tokens.data.length > 0 && (
				<SettingsList>
					{tokens.data.map((token) => (
						<AccessTokenRow
							key={token.id}
							token={token}
							onRevoke={() => setRevoking(token)}
						/>
					))}
				</SettingsList>
			)}
			<CreateTokenDialog
				open={createOpen}
				onOpenChange={setCreateOpen}
				onCreated={(token) => setCreated({ token })}
			/>
			<CreatedTokenDialog
				token={created?.token}
				onClose={() => setCreated(undefined)}
			/>
			<ConfirmDialog
				open={revoking !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setRevoking(undefined)
					}
				}}
				title="Revoke this token?"
				description={`Tools using "${revoking?.name}" stop working right away. This cannot be undone.`}
				confirmLabel="Revoke token"
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/user/access-tokens/{tokenId}", {
							params: { path: { tokenId: revoking?.id ?? "" } },
						})
					)
					await queryClient.invalidateQueries({
						queryKey: queryKeys.accessTokens(),
					})
					toast.success("Token revoked.")
				}}
			/>
		</SettingsSection>
	)
}

function AccessTokenRow({
	token,
	onRevoke,
}: {
	token: AccessToken
	onRevoke: () => void
}) {
	const locale = useLocale()
	const projectCount = token.projectIds?.length ?? 0
	return (
		<li className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
			<div className="flex min-w-0 flex-1 flex-col gap-1">
				<div className="flex flex-wrap items-center gap-2">
					<span className="font-medium">{token.name}</span>
					{displayScopes(token.scopes ?? []).map((scope) => (
						<Badge key={scope} variant="secondary">
							{scopeLabel(scope)}
						</Badge>
					))}
				</div>
				<span className="text-xs text-muted-foreground">
					{token.tokenPrefix}…
				</span>
				<span className="text-xs text-muted-foreground">
					{projectCount === 0
						? "All your projects"
						: `${projectCount} project${projectCount === 1 ? "" : "s"}`}
				</span>
			</div>
			<div className="flex flex-col gap-0.5 text-xs text-muted-foreground sm:text-right">
				<span>
					{token.expiresAt
						? `Expires ${formatDate(token.expiresAt, locale)}`
						: "Never expires"}
				</span>
				{token.lastUsedAt ? (
					<Hint content={formatDateTime(token.lastUsedAt, locale)}>
						<span>Last used {formatDate(token.lastUsedAt, locale)}</span>
					</Hint>
				) : (
					<span>Never used</span>
				)}
				<span>Created {formatDate(token.createdAt, locale)}</span>
			</div>
			<Button variant="outline" size="sm" onClick={onRevoke}>
				Revoke
			</Button>
		</li>
	)
}

function CreatedTokenDialog({
	token,
	onClose,
}: {
	token: string | undefined
	onClose: () => void
}) {
	const { origin } = rootRoute.useLoaderData()
	const command = mcpAddCommand(origin, token ?? "")
	return (
		<Dialog
			open={token !== undefined}
			onOpenChange={(open) => {
				if (!open) {
					onClose()
				}
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Your new token</DialogTitle>
					<DialogDescription>
						Copy it now. You cannot see it again.
					</DialogDescription>
				</DialogHeader>
				<div className="flex flex-col gap-3">
					<div className="rounded-md border bg-muted/50 p-3 font-mono text-xs break-all select-all">
						{token}
					</div>
					<CopyButton text={token ?? ""} label="Copy token" />
				</div>
				<div className="flex flex-col gap-2">
					<p className="text-sm font-medium">Connect Claude Code</p>
					<div className="rounded-md border bg-muted/50 p-3 font-mono text-xs break-all select-all">
						{command}
					</div>
					<CopyButton text={command} label="Copy command" />
				</div>
				<Alert>
					<AlertTitle>Store it somewhere safe</AlertTitle>
					<AlertDescription>
						If you lose it, revoke it and create a new one.
					</AlertDescription>
				</Alert>
				<DialogFooter>
					<Button onClick={onClose}>I have copied it</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	)
}

type CreateTokenDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	onCreated: (token: string) => void
}

function CreateTokenDialog({
	open,
	onOpenChange,
	onCreated,
}: CreateTokenDialogProps) {
	const queryClient = useQueryClient()
	const orgs = useSuspenseQuery(orgsQuery)
	const projectResults = useQueries({
		queries: orgs.data.map((org) => ({
			...projectsQuery(org.id),
			enabled: open,
		})),
	})
	const projects = projectResults.flatMap((result, index) =>
		(result.data ?? []).map((project) => ({
			id: project.id,
			label:
				orgs.data.length > 1
					? `${orgs.data[index]?.name} / ${project.name}`
					: project.name,
		}))
	)
	const [name, setName] = useState("")
	const [read, setRead] = useState(true)
	const [write, setWrite] = useState(false)
	const [projectIds, setProjectIds] = useState<string[]>([])
	const [expiry, setExpiry] = useState<ExpiryValue>("90")
	const scopes = selectedScopes(read, write)

	const reset = () => {
		setName("")
		setRead(true)
		setWrite(false)
		setProjectIds([])
		setExpiry("90")
	}

	const create = useMutation({
		mutationFn: async () => {
			const created = requireData(
				await api.POST("/api/v1/user/access-tokens", {
					body: {
						name: name.trim(),
						scopes,
						projectIds: projectIds.length > 0 ? projectIds : undefined,
						expiresInDays: expiryDays(expiry),
					},
				})
			)
			return created.token ?? ""
		},
		onSuccess: async (token) => {
			await queryClient.invalidateQueries({
				queryKey: queryKeys.accessTokens(),
			})
			reset()
			onOpenChange(false)
			onCreated(token)
		},
	})

	return (
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					reset()
					create.reset()
				}
				onOpenChange(next)
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Create access token</DialogTitle>
					<DialogDescription>
						Choose what the token can do and how long it lasts.
					</DialogDescription>
				</DialogHeader>
				<form
					onSubmit={(event) => {
						event.preventDefault()
						create.mutate()
					}}
				>
					<FieldGroup>
						<Field>
							<FieldLabel htmlFor="token-name">Name</FieldLabel>
							<Input
								id="token-name"
								autoComplete="off"
								required
								maxLength={100}
								placeholder="Claude Code"
								value={name}
								onChange={(event) => setName(event.target.value)}
							/>
						</Field>
						<Field>
							<FieldLabel>Access</FieldLabel>
							<label className="flex items-center gap-3 max-md:min-h-10">
								<Switch
									checked={read || write}
									disabled={write}
									onCheckedChange={setRead}
								/>
								<span>Read dashboards</span>
							</label>
							<label className="flex items-center gap-3 max-md:min-h-10">
								<Switch checked={write} onCheckedChange={setWrite} />
								<span>Write dashboards (includes read)</span>
							</label>
						</Field>
						<Field>
							<FieldLabel>Projects</FieldLabel>
							<p className="text-xs text-muted-foreground">
								Leave all off to allow every project.
							</p>
							{projects.length > 0 && (
								<ul className="max-h-40 divide-y overflow-y-auto rounded-md border">
									{projects.map((project) => (
										<li key={project.id}>
											<label className="flex items-center gap-3 px-3 py-2 max-md:min-h-11">
												<Switch
													checked={projectIds.includes(project.id)}
													onCheckedChange={(checked) =>
														setProjectIds((current) =>
															checked
																? [...current, project.id]
																: current.filter((id) => id !== project.id)
														)
													}
												/>
												<span className="min-w-0 flex-1 truncate">
													{project.label}
												</span>
											</label>
										</li>
									))}
								</ul>
							)}
						</Field>
						<Field>
							<FieldLabel htmlFor="token-expiry">Expires</FieldLabel>
							<Select
								items={expiryOptions}
								value={expiry}
								onValueChange={(next) => next && setExpiry(next)}
							>
								<SelectTrigger id="token-expiry" className="w-full">
									<SelectValue />
								</SelectTrigger>
								<SelectContent>
									{expiryOptions.map((option) => (
										<SelectItem key={option.value} value={option.value}>
											{option.label}
										</SelectItem>
									))}
								</SelectContent>
							</Select>
						</Field>
						{create.error && (
							<p role="alert" className="text-sm text-destructive">
								{errorMessage(create.error)}
							</p>
						)}
					</FieldGroup>
					<DialogFooter className="mt-4">
						<Button
							type="submit"
							disabled={
								create.isPending || name.trim() === "" || scopes.length === 0
							}
						>
							{create.isPending ? "Creating…" : "Create token"}
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	)
}
