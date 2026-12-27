import { pageTitle } from "@/lib/page-title"
import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { z } from "zod"
import { OrgAuditLogSection } from "@/components/org-settings/audit-log"
import { OrgDangerZone } from "@/components/org-settings/danger-zone"
import { OrgGeneralSection } from "@/components/org-settings/general"
import { OrgInvitesSection } from "@/components/org-settings/invites"
import { OrgMembersSection } from "@/components/org-settings/members"
import { PageHeader } from "@/components/shell/page-header"
import { SectionTabs } from "@/components/shell/section-tabs"
import { orgCanEdit, orgIsOwner } from "@/lib/project/entities"
import {
	orgInvitesQuery,
	orgMembersQuery,
} from "@/lib/queries/workspace/settings"

const sections = [
	{ value: "general", label: "General" },
	{ value: "members", label: "Members" },
	{ value: "audit", label: "Audit log" },
	{ value: "danger", label: "Danger zone" },
] as const

const searchSchema = z.object({
	section: z
		.enum(sections.map((section) => section.value))
		.default("general")
		.catch("general"),
})

export const Route = createFileRoute("/_app/$orgSlug/settings")({
	validateSearch: searchSchema,
	loaderDeps: ({ search }) => ({ section: search.section }),
	loader: async ({ context, deps }) => {
		if (deps.section === "members") {
			await context.queryClient.ensureQueryData(orgMembersQuery(context.org.id))
			if (orgCanEdit(context.org)) {
				await context.queryClient.ensureQueryData(
					orgInvitesQuery(context.org.id)
				)
			}
		}
	},
	component: OrgSettingsPage,
	head: ({ match }) => ({
		meta: [
			{
				title: pageTitle(`Organisation settings · ${match.context.org.name}`),
			},
		],
	}),
})

function OrgSettingsPage() {
	const { section } = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const { org } = Route.useRouteContext()

	const isOwner = orgIsOwner(org)
	const canEdit = orgCanEdit(org)

	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Settings" description={org.name} />
			{!canEdit && (
				<p className="text-muted-foreground">
					Only owners and admins can change these settings.
				</p>
			)}
			<SectionTabs
				sections={sections.filter((item) => item.value !== "audit" || canEdit)}
				value={section}
				onValueChange={(next) => void navigate({ search: { section: next } })}
			/>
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
