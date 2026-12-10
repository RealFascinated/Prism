import {
	useMutation,
	useQueryClient,
	useSuspenseQuery,
} from "@tanstack/react-query"
import { useNavigate, useRouteContext } from "@tanstack/react-router"
import { useState } from "react"
import { toast } from "sonner"
import type { components } from "@/api/schema"
import { useLocale } from "@/components/locale-provider"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { RoleSelect, roleLabel } from "@/components/role-select"
import { SettingsList, SettingsSection } from "@/components/settings-section"
import { Badge } from "@/components/ui/badge"
import { Button } from "@/components/ui/button"
import { api } from "@/lib/api"
import { errorMessage } from "@/lib/api-error"
import { requireOk } from "@/lib/api-request"
import { formatDate } from "@/lib/format"
import { orgMembersQuery } from "@/lib/queries/settings"
import { queryKeys } from "@/lib/queries/keys"

type OrgRole = NonNullable<components["schemas"]["OrgMemberResponse"]["role"]>
type OrgMember = components["schemas"]["OrgMemberResponse"]

const ownerRoles = ["OWNER", "ADMIN", "MEMBER"] as const
const adminRoles = ["ADMIN", "MEMBER"] as const

type MembersSectionProps = { orgId: string; myRole: OrgRole }

/** Mirrors the server rules: owners manage everyone, admins only plain members. */
function canManage(myRole: OrgRole, target: OrgRole) {
	return myRole === "OWNER" || (myRole === "ADMIN" && target === "MEMBER")
}

export function OrgMembersSection({ orgId, myRole }: MembersSectionProps) {
	const members = useSuspenseQuery(orgMembersQuery(orgId))
	const locale = useLocale()
	const { user: me } = useRouteContext({ from: "/_app" })
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const [removing, setRemoving] = useState<OrgMember>()

	const changeRole = useMutation({
		mutationFn: async (input: { userId: string; role: OrgRole }) => {
			requireOk(
				await api.PATCH("/api/v1/orgs/{orgId}/members/{userId}", {
					params: { path: { orgId, userId: input.userId } },
					body: { role: input.role },
				})
			)
		},
		onSuccess: async () => {
			await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
			toast.success("Role changed.")
		},
		onError: (error) => toast.error(errorMessage(error)),
	})

	const ownerCount = members.data.filter(
		(member) => member.role === "OWNER"
	).length

	const removingSelf = !!removing && removing.userId === me.id

	return (
		<SettingsSection
			title="Members"
			description="Owners can do everything. Admins manage projects and members. Members see the projects they are added to."
		>
			<SettingsList>
				{members.data.map((member) => {
					const isMe = member.userId === me.id
					const lastOwner = member.role === "OWNER" && ownerCount <= 1
					const manageable = !isMe && canManage(myRole, member.role ?? "MEMBER")
					return (
						<li
							key={member.userId}
							className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3"
						>
							<div className="flex min-w-0 flex-1 flex-col leading-tight max-sm:basis-full">
								<span className="truncate font-medium">
									{member.displayName}
									{isMe && (
										<span className="font-normal text-muted-foreground">
											{" "}
											(you)
										</span>
									)}
								</span>
								<span className="truncate text-xs text-muted-foreground">
									{member.email} · Joined {formatDate(member.joinedAt, locale)}
								</span>
							</div>
							{manageable ? (
								<RoleSelect
									aria-label={`Role of ${member.displayName}`}
									value={member.role ?? "MEMBER"}
									roles={myRole === "OWNER" ? ownerRoles : adminRoles}
									disabled={changeRole.isPending}
									onChange={(role) =>
										changeRole.mutate({ userId: member.userId ?? "", role })
									}
								/>
							) : (
								<Badge variant="secondary">{roleLabel(member.role)}</Badge>
							)}
							{(isMe || manageable) && (
								<Button
									variant="outline"
									size="sm"
									disabled={lastOwner}
									onClick={() => setRemoving(member)}
								>
									{isMe ? "Leave" : "Remove"}
								</Button>
							)}
						</li>
					)
				})}
			</SettingsList>
			<ConfirmDialog
				open={removing !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setRemoving(undefined)
					}
				}}
				title={
					removingSelf ? "Leave this organisation?" : "Remove this member?"
				}
				description={
					removingSelf
						? "You lose access to its projects. Someone must add you again to get back in."
						: `${removing?.displayName} loses access to the organisation and its projects.`
				}
				confirmLabel={removingSelf ? "Leave" : "Remove"}
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/orgs/{orgId}/members/{userId}", {
							params: { path: { orgId, userId: removing?.userId ?? "" } },
						})
					)
					await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
					if (removingSelf) {
						await navigate({ to: "/" })
					}
					toast.success(
						removingSelf ? "You left the organisation." : "Member removed."
					)
				}}
			/>
		</SettingsSection>
	)
}
