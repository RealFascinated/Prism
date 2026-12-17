import { createFileRoute, useNavigate } from "@tanstack/react-router"
import { ArchiveIcon } from "lucide-react"
import { z } from "zod"
import { PageHeader } from "@/components/page-header"
import { ProjectIcon } from "@/components/project-icon"
import { ProjectNotFound } from "@/components/project-not-found"
import { ActorsSection } from "@/components/project-settings/actors"
import { VoteSitesSection } from "@/components/games/minecraft/vote-sites"
import { ApiKeysSection } from "@/components/project-settings/api-keys"
import { DataSection } from "@/components/project-settings/data"
import { DangerZone } from "@/components/project-settings/danger-zone"
import { GeneralSection } from "@/components/project-settings/general"
import { GettingStarted } from "@/components/getting-started"
import { MembersSection } from "@/components/project-settings/members"
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert"
import { actorKindsQuery, actorPresetsQuery } from "@/lib/queries/actors"
import { apiKeysQuery, projectMembersQuery } from "@/lib/queries/settings"
import { SectionTabs } from "@/components/section-tabs"
import { projectIsAdmin } from "@/lib/entities"
import { useProject } from "@/lib/use-project"

const sections = [
	{ value: "general", label: "General" },
	{ value: "api-keys", label: "API keys" },
	{ value: "actors", label: "Actors" },
	{ value: "vote-sites", label: "Vote sites" },
	{ value: "send-events", label: "Send events" },
	{ value: "members", label: "Members" },
	{ value: "data", label: "Data" },
	{ value: "danger", label: "Danger zone" },
] as const

const searchSchema = z.object({
	section: z
		.enum(sections.map((section) => section.value))
		.default("general")
		.catch("general"),
})

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/settings")({
	validateSearch: searchSchema,
	loaderDeps: ({ search }) => ({ section: search.section }),
	loader: async ({ context, deps }) => {
		if (deps.section === "api-keys") {
			await context.queryClient.ensureQueryData(
				apiKeysQuery(context.project.id)
			)
		}
		if (deps.section === "actors") {
			await Promise.all([
				context.queryClient.ensureQueryData(
					actorPresetsQuery(context.project.id)
				),
				context.queryClient.ensureQueryData(
					actorKindsQuery(context.project.id)
				),
			])
		}
		if (deps.section === "members") {
			await context.queryClient.ensureQueryData(
				projectMembersQuery(context.project.id)
			)
		}
	},
	component: ProjectSettingsPage,
})

function ProjectSettingsPage() {
	const { orgSlug, projectSlug } = Route.useParams()
	const { section } = Route.useSearch()
	const navigate = useNavigate({ from: Route.fullPath })
	const { org, project } = useProject(orgSlug, projectSlug)

	if (!org || !project) {
		return <ProjectNotFound />
	}
	const isAdmin = projectIsAdmin(project)
	const archived = !!project.archivedAt
	const canEdit = isAdmin && !archived
	const isMinecraft = project.type === "minecraft"
	const visibleSections = sections.filter(
		(item) =>
			(isAdmin || item.value !== "data") &&
			(isMinecraft || item.value !== "vote-sites")
	)

	return (
		<div className="flex flex-col gap-5">
			<div className="flex items-center gap-3">
				<ProjectIcon project={project} size="md" />
				<PageHeader title="Settings" description={project.name} />
			</div>
			{archived && (
				<Alert>
					<ArchiveIcon />
					<AlertTitle>This project is archived</AlertTitle>
					<AlertDescription>
						It does not accept events and cannot be changed.
						{isAdmin
							? " Unarchive it in the danger zone to make changes."
							: " Ask a project admin to unarchive it."}
					</AlertDescription>
				</Alert>
			)}
			{!isAdmin && (
				<p className="text-muted-foreground">
					Only project admins can change these settings.
				</p>
			)}
			<SectionTabs
				sections={visibleSections}
				value={section}
				onValueChange={(next) => void navigate({ search: { section: next } })}
			/>
			<div className="max-w-3xl">
				{section === "general" && (
					<GeneralSection
						orgSlug={orgSlug}
						project={project}
						projectId={project.id}
						name={project.name}
						slug={project.slug}
						retentionDays={project.retentionDays}
						canEdit={canEdit}
					/>
				)}
				{section === "api-keys" && (
					<ApiKeysSection projectId={project.id} canEdit={canEdit} />
				)}
				{section === "actors" && (
					<ActorsSection
						key={project.id}
						projectId={project.id}
						canEdit={canEdit}
					/>
				)}
				{section === "vote-sites" && isMinecraft && (
					<VoteSitesSection projectId={project.id} canEdit={canEdit} />
				)}
				{section === "send-events" && (
					<GettingStarted orgSlug={orgSlug} projectSlug={projectSlug} />
				)}
				{section === "members" && (
					<MembersSection
						orgId={org.id}
						projectId={project.id}
						canEdit={canEdit}
					/>
				)}
				{section === "data" && isAdmin && (
					<DataSection projectId={project.id} canEdit={canEdit} />
				)}
				{section === "danger" && (
					<DangerZone
						orgSlug={orgSlug}
						projectId={project.id}
						projectName={project.name}
						archived={archived}
						canEdit={isAdmin}
					/>
				)}
			</div>
		</div>
	)
}
