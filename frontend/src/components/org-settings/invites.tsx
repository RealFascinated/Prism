import {
	useMutation,
	useQuery,
	useQueryClient,
	useSuspenseQuery,
} from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import type { components } from "@/api/schema"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { RoleSelect, roleLabel } from "@/components/role-select"
import { SettingsList, SettingsSection } from "@/components/settings-section"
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
import { Switch } from "@/components/ui/switch"
import { api } from "@/lib/api"
import { errorMessage } from "@/lib/api-error"
import { requireData, requireOk } from "@/lib/api-request"
import { formatDate } from "@/lib/format"
import {
	toProjectGrants,
	type InviteOrgRole,
	type ProjectAccess,
	type ProjectGrantRole,
} from "@/lib/invites"
import { queryKeys } from "@/lib/queries/keys"
import { projectsQuery } from "@/lib/queries/orgs"
import { orgInvitesQuery } from "@/lib/queries/settings"

type Invite = components["schemas"]["InviteResponse"]

const inviteRoles = ["ADMIN", "MEMBER"] as const
const projectRoles = ["VIEWER", "EDITOR", "ADMIN"] as const

export function OrgInvitesSection({ orgId }: { orgId: string }) {
	const invites = useSuspenseQuery(orgInvitesQuery(orgId))
	const locale = useLocale()
	const queryClient = useQueryClient()
	const [inviteOpen, setInviteOpen] = useState(false)
	const [revoking, setRevoking] = useState<Invite>()

	const invalidate = () =>
		queryClient.invalidateQueries({ queryKey: queryKeys.orgInvites(orgId) })

	const resend = useMutation({
		mutationFn: async (inviteId: string) =>
			requireData(
				await api.POST("/api/v1/orgs/{orgId}/invites/{inviteId}/resend", {
					params: { path: { orgId, inviteId } },
				})
			),
		onSuccess: async () => {
			await invalidate()
			toast.success("Invite sent again.")
		},
		onError: (error) => toast.error(errorMessage(error)),
	})

	return (
		<SettingsSection
			title="Invites"
			description="People you invited who haven't joined yet."
			action={
				<Button size="sm" onClick={() => setInviteOpen(true)}>
					Invite member
				</Button>
			}
		>
			{invites.data.length === 0 && (
				<EmptyState
					title="No pending invites"
					description="Invite people by email to add them to your organisation."
				/>
			)}
			{invites.data.length > 0 && (
				<SettingsList>
					{invites.data.map((invite) => (
						<li
							key={invite.id}
							className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3"
						>
							<div className="flex min-w-0 flex-1 flex-col leading-tight max-sm:basis-full">
								<span className="truncate font-medium">{invite.email}</span>
								<span className="truncate text-xs text-muted-foreground">
									{invite.expired
										? "Expired"
										: `Expires ${formatDate(invite.expiresAt, locale)}`}
									{invite.invitedByName &&
										` · Invited by ${invite.invitedByName}`}
								</span>
							</div>
							<Badge variant="secondary">{roleLabel(invite.orgRole)}</Badge>
							<Button
								variant="outline"
								size="sm"
								disabled={resend.isPending}
								onClick={() => resend.mutate(invite.id ?? "")}
							>
								Resend
							</Button>
							<Button
								variant="outline"
								size="sm"
								onClick={() => setRevoking(invite)}
							>
								Revoke
							</Button>
						</li>
					))}
				</SettingsList>
			)}
			<InviteMemberDialog
				orgId={orgId}
				open={inviteOpen}
				onOpenChange={setInviteOpen}
				onInvited={invalidate}
			/>
			<ConfirmDialog
				open={revoking !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setRevoking(undefined)
					}
				}}
				title="Revoke this invite?"
				description={`${revoking?.email} can no longer join with this invite.`}
				confirmLabel="Revoke"
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/orgs/{orgId}/invites/{inviteId}", {
							params: { path: { orgId, inviteId: revoking?.id ?? "" } },
						})
					)
					await invalidate()
					toast.success("Invite revoked.")
				}}
			/>
		</SettingsSection>
	)
}

type InviteMemberDialogProps = {
	orgId: string
	open: boolean
	onOpenChange: (open: boolean) => void
	onInvited: () => Promise<unknown>
}

function InviteMemberDialog({
	orgId,
	open,
	onOpenChange,
	onInvited,
}: InviteMemberDialogProps) {
	const projects = useQuery({ ...projectsQuery(orgId), enabled: open })
	const [email, setEmail] = useState("")
	const [orgRole, setOrgRole] = useState<InviteOrgRole>("MEMBER")
	const [access, setAccess] = useState<ProjectAccess>({})

	const reset = () => {
		setEmail("")
		setOrgRole("MEMBER")
		setAccess({})
	}

	const invite = useMutation({
		mutationFn: async () =>
			requireData(
				await api.POST("/api/v1/orgs/{orgId}/invites", {
					params: { path: { orgId } },
					body: {
						email: email.trim(),
						orgRole,
						projectGrants: toProjectGrants(orgRole, access),
					},
				})
			),
		onSuccess: async () => {
			await onInvited()
			toast.success("Invite sent.")
			reset()
			onOpenChange(false)
		},
	})

	const setProjectRole = (projectId: string, role: ProjectGrantRole) =>
		setAccess((current) => ({ ...current, [projectId]: role }))

	const toggleProject = (projectId: string, selected: boolean) =>
		setAccess((current) => {
			const { [projectId]: _removed, ...rest } = current
			return selected ? { ...rest, [projectId]: "VIEWER" } : rest
		})

	return (
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					reset()
					invite.reset()
				}
				onOpenChange(next)
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Invite member</DialogTitle>
					<DialogDescription>
						We'll email them a link to join.
					</DialogDescription>
				</DialogHeader>
				<form
					id="invite-member-form"
					onSubmit={(event) => {
						event.preventDefault()
						invite.mutate()
					}}
				>
					<FieldGroup>
						<Field>
							<FieldLabel htmlFor="invite-email">Email</FieldLabel>
							<Input
								id="invite-email"
								type="email"
								autoComplete="off"
								required
								maxLength={254}
								value={email}
								onChange={(event) => setEmail(event.target.value)}
							/>
						</Field>
						<Field>
							<FieldLabel htmlFor="invite-role">Role</FieldLabel>
							<RoleSelect
								id="invite-role"
								value={orgRole}
								roles={inviteRoles}
								onChange={setOrgRole}
							/>
						</Field>
						{orgRole === "MEMBER" && (
							<Field>
								<FieldLabel>Project access</FieldLabel>
								{projects.data?.length === 0 && (
									<p className="text-xs text-muted-foreground">
										This organisation has no projects yet.
									</p>
								)}
								<ul className="flex max-h-56 flex-col divide-y overflow-y-auto rounded-lg border">
									{(projects.data ?? []).map((project) => {
										const role = access[project.id]
										return (
											<li
												key={project.id}
												className="flex items-center gap-3 px-3 py-2 max-md:min-h-11"
											>
												<Switch
													aria-label={`Access to ${project.name}`}
													checked={role !== undefined}
													onCheckedChange={(checked) =>
														toggleProject(project.id, checked)
													}
												/>
												<span className="min-w-0 flex-1 truncate">
													{project.name}
												</span>
												{role && (
													<RoleSelect
														aria-label={`Role in ${project.name}`}
														value={role}
														roles={projectRoles}
														onChange={(next) =>
															setProjectRole(project.id, next)
														}
													/>
												)}
											</li>
										)
									})}
								</ul>
							</Field>
						)}
						{(invite.error || projects.error) && (
							<p role="alert" className="text-sm text-destructive">
								{errorMessage(invite.error ?? projects.error)}
							</p>
						)}
					</FieldGroup>
				</form>
				<DialogFooter>
					<Button
						type="submit"
						form="invite-member-form"
						disabled={!email.trim() || invite.isPending}
					>
						{invite.isPending ? "Sending…" : "Send invite"}
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	)
}
