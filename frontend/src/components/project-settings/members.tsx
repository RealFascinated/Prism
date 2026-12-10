import {
	useMutation,
	useQuery,
	useQueryClient,
	useSuspenseQuery,
} from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import type { components } from "@/api/schema"
import { useLocale } from "@/components/locale-provider"
import { ConfirmDialog } from "@/components/confirm-dialog"
import { EmptyState } from "@/components/empty-state"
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
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"
import { api } from "@/lib/api"
import { errorMessage, toApiError } from "@/lib/api-error"
import { requireOk } from "@/lib/api-request"
import { formatDate } from "@/lib/format"
import { orgMembersQuery, projectMembersQuery } from "@/lib/queries/settings"
import { queryKeys } from "@/lib/queries/keys"

type ProjectRole = NonNullable<
	components["schemas"]["ProjectMemberResponse"]["role"]
>
type ProjectMember = components["schemas"]["ProjectMemberResponse"]

const projectRoles = ["VIEWER", "EDITOR", "ADMIN"] as const

const roleHelp: Record<string, string> = {
	VIEWER: "Can view data.",
	EDITOR: "Can view data and edit dashboards.",
	ADMIN: "Can also change settings, keys and members.",
}

type MembersSectionProps = {
	orgId: string
	projectId: string
	canEdit: boolean
}

export function MembersSection({
	orgId,
	projectId,
	canEdit,
}: MembersSectionProps) {
	const locale = useLocale()
	const members = useSuspenseQuery(projectMembersQuery(projectId))
	const queryClient = useQueryClient()
	const [addOpen, setAddOpen] = useState(false)
	const [removing, setRemoving] = useState<ProjectMember>()

	const invalidate = () =>
		queryClient.invalidateQueries({
			queryKey: queryKeys.projectMembers(projectId),
		})

	const changeRole = useMutation({
		mutationFn: async (input: { userId: string; role: ProjectRole }) => {
			requireOk(
				await api.PATCH("/api/v1/projects/{projectId}/members/{userId}", {
					params: { path: { projectId, userId: input.userId } },
					body: { role: input.role },
				})
			)
		},
		onSuccess: async () => {
			await invalidate()
			toast.success("Role changed.")
		},
		onError: (error) => toast.error(errorMessage(error)),
	})

	return (
		<SettingsSection
			title="Members"
			description="Organisation owners and admins can always manage this project. Add other people here to give them access."
			action={
				canEdit && (
					<Button size="sm" onClick={() => setAddOpen(true)}>
						Add member
					</Button>
				)
			}
		>
			{members.data.length === 0 && (
				<EmptyState
					title="No members yet"
					description="Add people from your organisation to give them access."
				/>
			)}
			{members.data.length > 0 && (
				<SettingsList>
					{members.data.map((member) => (
						<li
							key={member.userId}
							className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3"
						>
							<div className="flex min-w-0 flex-1 flex-col leading-tight max-sm:basis-full">
								<span className="truncate font-medium">
									{member.displayName}
								</span>
								<span className="truncate text-xs text-muted-foreground">
									{member.email} · Added {formatDate(member.addedAt, locale)}
								</span>
							</div>
							{canEdit ? (
								<>
									<RoleSelect
										aria-label={`Role of ${member.displayName}`}
										value={member.role ?? "VIEWER"}
										roles={projectRoles}
										disabled={changeRole.isPending}
										onChange={(role) =>
											changeRole.mutate({
												userId: member.userId ?? "",
												role,
											})
										}
									/>
									<Button
										variant="outline"
										size="sm"
										onClick={() => setRemoving(member)}
									>
										Remove
									</Button>
								</>
							) : (
								<Badge variant="secondary">{roleLabel(member.role)}</Badge>
							)}
						</li>
					))}
				</SettingsList>
			)}
			<AddMemberDialog
				orgId={orgId}
				projectId={projectId}
				existingUserIds={members.data.map((member) => member.userId)}
				open={addOpen}
				onOpenChange={setAddOpen}
				onAdded={invalidate}
			/>
			<ConfirmDialog
				open={removing !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setRemoving(undefined)
					}
				}}
				title="Remove this member?"
				description={`${removing?.displayName} loses access to this project. They stay in the organisation.`}
				confirmLabel="Remove"
				destructive
				onConfirm={async () => {
					requireOk(
						await api.DELETE("/api/v1/projects/{projectId}/members/{userId}", {
							params: { path: { projectId, userId: removing?.userId ?? "" } },
						})
					)
					await invalidate()
					toast.success("Member removed.")
				}}
			/>
		</SettingsSection>
	)
}

type AddMemberDialogProps = {
	orgId: string
	projectId: string
	existingUserIds: (string | undefined)[]
	open: boolean
	onOpenChange: (open: boolean) => void
	onAdded: () => Promise<unknown>
}

function AddMemberDialog({
	orgId,
	projectId,
	existingUserIds,
	open,
	onOpenChange,
	onAdded,
}: AddMemberDialogProps) {
	const orgMembers = useQuery({ ...orgMembersQuery(orgId), enabled: open })
	const [userId, setUserId] = useState<string>()
	const [role, setRole] = useState<ProjectRole>("VIEWER")
	const candidates = (orgMembers.data ?? [])
		.filter((member) => !existingUserIds.includes(member.userId))
		.map((member) => ({
			value: member.userId ?? "",
			label: `${member.displayName} (${member.email})`,
		}))

	const mutation = useMutation({
		mutationFn: async () => {
			const { error, response } = await api.POST(
				"/api/v1/projects/{projectId}/members",
				{
					params: { path: { projectId } },
					body: { userId: userId ?? "", role: role },
				}
			)
			if (!response.ok) {
				throw toApiError(error, response)
			}
		},
		onSuccess: async () => {
			await onAdded()
			toast.success("Member added.")
			setUserId(undefined)
			setRole("VIEWER")
			onOpenChange(false)
		},
	})

	return (
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					setUserId(undefined)
					mutation.reset()
				}
				onOpenChange(next)
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Add member</DialogTitle>
					<DialogDescription>
						Choose someone from your organisation.
					</DialogDescription>
				</DialogHeader>
				<FieldGroup>
					<Field>
						<FieldLabel htmlFor="member-user">Person</FieldLabel>
						<Select
							items={candidates}
							value={userId ?? null}
							onValueChange={(next) => setUserId(next ?? undefined)}
						>
							<SelectTrigger id="member-user" className="w-full">
								<SelectValue
									placeholder={
										orgMembers.isPending ? "Loading…" : "Select a person"
									}
								/>
							</SelectTrigger>
							<SelectContent>
								{candidates.map((candidate) => (
									<SelectItem key={candidate.value} value={candidate.value}>
										{candidate.label}
									</SelectItem>
								))}
							</SelectContent>
						</Select>
						{orgMembers.data && candidates.length === 0 && (
							<p className="text-xs text-muted-foreground">
								Everyone in the organisation is already a member.
							</p>
						)}
					</Field>
					<Field>
						<FieldLabel htmlFor="member-role">Role</FieldLabel>
						<RoleSelect
							id="member-role"
							value={role}
							roles={projectRoles}
							onChange={setRole}
						/>
						<p className="text-xs text-muted-foreground">{roleHelp[role]}</p>
					</Field>
					{(mutation.error || orgMembers.error) && (
						<p role="alert" className="text-sm text-destructive">
							{errorMessage(mutation.error ?? orgMembers.error)}
						</p>
					)}
				</FieldGroup>
				<DialogFooter>
					<Button
						disabled={!userId || mutation.isPending}
						onClick={() => mutation.mutate()}
					>
						{mutation.isPending ? "Adding…" : "Add member"}
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	)
}
