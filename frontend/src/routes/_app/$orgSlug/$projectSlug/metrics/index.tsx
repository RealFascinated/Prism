import { createFileRoute } from "@tanstack/react-router"
import { MetricList } from "@/components/metrics/metric-list"
import { ProjectNotFound } from "@/components/shell/project-not-found"
import { pageTitle } from "@/lib/page-title"
import { useProject } from "@/lib/project/use-project"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/metrics/")({
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: pageTitle("Metrics") }] }),
	component: MetricsPage,
})

function MetricsPage() {
	const { orgSlug, projectSlug } = Route.useParams()
	const { project } = useProject(orgSlug, projectSlug)

	if (!project) {
		return <ProjectNotFound />
	}
	return (
		<MetricList
			orgSlug={orgSlug}
			projectSlug={projectSlug}
			projectId={project.id}
		/>
	)
}
