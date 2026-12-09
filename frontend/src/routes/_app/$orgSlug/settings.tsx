import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { z } from "zod"
import { EmptyState } from "@/components/empty-state"
import { OrgAuditLogSection } from "@/components/org-settings/audit-log"
import { OrgDangerZone } from "@/components/org-settings/danger-zone"
import { OrgGeneralSection } from "@/components/org-settings/general"
import { OrgInvitesSection } from "@/components/org-settings/invites"
import { OrgMembersSection } from "@/components/org-settings/members"
import { PageHeader } from "@/components/page-header"
import { Tabs, TabsList, TabsTrigger } from "@/components/ui/tabs"
import { orgInvitesQuery, orgMembersQuery } from "@/lib/queries/settings"
import { useProject } from "@/lib/use-project"

const sections = [
	{ value: "general", label: "General" },
	{ value: "members", label: "Members" },
	{ value: "audit", label: "Audit log" },
	{ value: "danger", label: "Danger zone" },
] as const

const searchSchema = z.object({
	section: z
		.enum(["general", "members", "audit", "danger"])
		.default("general")
		.catch("general"),
})

export const Route = createFileRoute("/_app/$orgSlug/settings")({
	validateSearch: searchSchema,
	loaderDeps: ({ search }) => ({ section: search.section }),
	loader: async ({ context, deps }) => {
		if (deps.section === "members") {
			await context.queryClient.ensureQueryData(orgMembersQuery(context.org.id))
			if (context.org.role === "OWNER" || context.org.role === "ADMIN") {
				await context.queryClient.ensureQueryData(
					orgInvitesQuery(context.org.id)
				)
			}
		}
	},
	component: OrgSettingsPage,
})

function OrgSettingsPage() {
	const { orgSlug } = Route.useParams()
	const { section } = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const { org } = useProject(orgSlug, "")

	if (!org) {
		return (
			<EmptyState
				title="Organisation not found"
				description="It may not exist, or you may not be a member."
			/>
		)
	}
	const isOwner = org.role === "OWNER"
	const canEdit = isOwner || org.role === "ADMIN"

	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Settings" description={org.name} />
			{!canEdit && (
				<p className="text-muted-foreground">
					Only owners and admins can change these settings.
				</p>
			)}
			<Tabs
				value={section}
				onValueChange={(next) =>
					void navigate({
						search: { section: next as (typeof sections)[number]["value"] },
					})
				}
			>
				<TabsList variant="line">
					{sections
						.filter((item) => item.value !== "audit" || canEdit)
						.map((item) => (
							<TabsTrigger key={item.value} value={item.value}>
								{item.label}
							</TabsTrigger>
						))}
				</TabsList>
			</Tabs>
			<div className="max-w-3xl">
				{section === "general" && (
					<OrgGeneralSection
						orgId={org.id}
						name={org.name}
						slug={org.slug}
						canEdit={canEdit}
					/>
				)}
				{section === "members" && (
					<div className="flex flex-col gap-8">
						<OrgMembersSection orgId={org.id} myRole={org.role} />
						{canEdit && <OrgInvitesSection orgId={org.id} />}
					</div>
				)}
				{section === "audit" && canEdit && (
					<OrgAuditLogSection orgId={org.id} />
				)}
				{section === "danger" && (
					<OrgDangerZone orgId={org.id} orgName={org.name} isOwner={isOwner} />
				)}
			</div>
		</div>
	)
}
