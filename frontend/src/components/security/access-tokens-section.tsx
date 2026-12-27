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
import { OptionSelect } from "@/components/shared/option-select"
import { FormDialog } from "@/components/shared/form-dialog"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { CopyButton } from "@/components/shared/copy-button"
import { EmptyState } from "@/components/shared/empty-state"
import { useLocale } from "@/components/providers/locale-provider"
import { SecretRevealDialog } from "@/components/shared/secret-reveal-dialog"
import { SettingsList } from "@/components/shared/settings-section"
import { SettingsRow } from "@/components/shared/settings-row"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { Field, FieldLabel } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Switch } from "@/components/ui/switch"
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group"
import {
	displayScopes,
	expiryDays,
	expiryOptions,
	mcpAddCommand,
	scopeLabel,
	selectedScopes,
	type ExpiryValue,
} from "@/lib/account/access-tokens"
import { api } from "@/lib/http/api"
import { requireData, requireOk } from "@/lib/http/api-request"
import { formatDate } from "@/lib/format/format"
import { queryKeys } from "@/lib/queries/keys"
import { orgsQuery, projectsQuery } from "@/lib/queries/workspace/orgs"
import { accessTokensQuery } from "@/lib/queries/workspace/settings"
import { Timestamp } from "@/components/shared/timestamp"

type AccessToken = components["schemas"]["AccessTokenResponse"]

const rootRoute = getRouteApi("__root__")

export function AccessTokensSection() {
	const tokens = useSuspenseQuery(accessTokensQuery)
	const queryClient = useQueryClient()
	const [createOpen, setCreateOpen] = useState(false)
	const [created, setCreated] = useState<string>()
	const [revoking, setRevoking] = useState<AccessToken>()

	return (
		<div className="flex flex-col gap-5">
			<div className="flex flex-wrap items-center justify-between gap-3">
				<p className="text-muted-foreground">
					Use tokens to connect tools to your dashboards.
				</p>
				<Button size="sm" onClick={() => setCreateOpen(true)}>
					Create token
				</Button>
			</div>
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
				onCreated={setCreated}
			/>
			<CreatedTokenDialog
				token={created}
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
		</div>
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
	const projectIds = token.projectIds
	return (
		<SettingsRow>
			<div className="flex min-w-0 flex-1 flex-col gap-1">
				<div className="flex flex-wrap items-center gap-2">
					<span className="font-medium">{token.name}</span>
					{displayScopes(token.scopes).map((scope) => (
						<Badge key={scope} variant="secondary">
							{scopeLabel(scope)}
						</Badge>
					))}
				</div>
				<span className="text-xs text-muted-foreground">
					{token.tokenPrefix}…
				</span>
				<span className="text-xs text-muted-foreground">
					{!projectIds
						? "All your projects"
						: `${projectIds.length} project${projectIds.length === 1 ? "" : "s"}`}
				</span>
			</div>
			<div className="flex flex-col gap-0.5 text-xs text-muted-foreground sm:text-right">
				<span>
					{token.expiresAt
						? `Expires ${formatDate(token.expiresAt, locale)}`
						: "Never expires"}
				</span>
				{token.lastUsedAt ? (
					<span>
						Last used <Timestamp value={token.lastUsedAt} />
					</span>
				) : (
					<span>Never used</span>
				)}
				{token.createdAt && (
					<span>
						Created <Timestamp value={token.createdAt} />
					</span>
				)}
			</div>
			<Button variant="outline" size="sm" onClick={onRevoke}>
				Revoke
			</Button>
		</SettingsRow>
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
		<SecretRevealDialog
			title="Your new token"
			secret={token}
			copyLabel="Copy token"
			onClose={onClose}
		>
			<div className="flex flex-col gap-2">
				<p className="text-sm font-medium">Connect Claude Code</p>
				<div className="rounded-md border bg-muted/50 p-3 font-mono text-xs break-all select-all">
					{command}
				</div>
				<CopyButton text={command} label="Copy command" />
			</div>
		</SecretRevealDialog>
	)
}

type ProjectAccess = "selected" | "all"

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
	const [projectAccess, setProjectAccess] = useState<ProjectAccess>("selected")
	const [projectIds, setProjectIds] = useState<string[]>([])
	const [expiry, setExpiry] = useState<ExpiryValue>("90")
	const scopes = selectedScopes(read, write)
	const hasProjectChoice = projectAccess === "all" || projectIds.length > 0
	let projectHelp: string | undefined
	if (projectAccess === "all") {
		projectHelp = "Includes projects you get access to later."
	} else if (projectResults.some((result) => result.isError)) {
		projectHelp = "Some projects could not be loaded. Close this and try again."
	} else if (
		projects.length === 0 &&
		projectResults.every((result) => result.isSuccess)
	) {
		projectHelp = "You have no projects yet."
	} else if (projectIds.length === 0) {
		projectHelp = "Choose at least one project."
	}

	const reset = () => {
		setName("")
		setRead(true)
		setWrite(false)
		setProjectAccess("selected")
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
						projectIds: projectAccess === "all" ? undefined : projectIds,
						expiresInDays: expiryDays(expiry),
					},
				})
			)
			return created.token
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
		<FormDialog
			open={open}
			onOpenChange={onOpenChange}
			onClose={() => {
				reset()
				create.reset()
			}}
			title="Create access token"
			description="Choose what the token can do and how long it lasts."
			onSubmit={() => create.mutate()}
			error={create.error}
			pending={create.isPending}
			submitLabel="Create token"
			pendingLabel="Creating…"
			submitDisabled={
				name.trim() === "" || scopes.length === 0 || !hasProjectChoice
			}
		>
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
				<FieldLabel id="token-projects-label">Projects</FieldLabel>
				<ToggleGroup
					variant="outline"
					aria-labelledby="token-projects-label"
					className="grid w-full grid-cols-2"
					value={[projectAccess]}
					onValueChange={(next) => {
						const chosen = next[0]
						if (chosen === "selected" || chosen === "all") {
							setProjectAccess(chosen)
						}
					}}
				>
					<ToggleGroupItem
						value="selected"
						className="aria-pressed:border-primary aria-pressed:bg-muted aria-pressed:ring-1 aria-pressed:ring-primary"
					>
						Selected projects
					</ToggleGroupItem>
					<ToggleGroupItem
						value="all"
						className="aria-pressed:border-primary aria-pressed:bg-muted aria-pressed:ring-1 aria-pressed:ring-primary"
					>
						All projects
					</ToggleGroupItem>
				</ToggleGroup>
				{projectHelp && (
					<p className="text-xs text-muted-foreground">{projectHelp}</p>
				)}
				{projectAccess === "selected" && projects.length > 0 && (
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
				<FieldLabel htmlFor="token-expiry">Expires (optional)</FieldLabel>
				<OptionSelect
					id="token-expiry"
					className="w-full"
					value={expiry}
					options={
						Object.fromEntries(
							expiryOptions.map((option) => [option.value, option.label])
						) as Record<ExpiryValue, string>
					}
					onValueChange={setExpiry}
				/>
			</Field>
		</FormDialog>
	)
}
