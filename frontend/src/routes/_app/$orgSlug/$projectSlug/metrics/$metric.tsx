import { createFileRoute } from "@tanstack/react-router"
import { MetricDetail } from "@/components/metric-detail"
import { ProjectNotFound } from "@/components/project-not-found"
import { pageTitle } from "@/lib/page-title"
import { useProject } from "@/lib/use-project"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/metrics/$metric"
)({
	staticData: { fullWidth: true },
	head: ({ params }) => ({ meta: [{ title: pageTitle(params.metric) }] }),
	component: MetricPage,
})

function MetricPage() {
	const { orgSlug, projectSlug, metric } = Route.useParams()
	const { project } = useProject(orgSlug, projectSlug)

	if (!project) {
		return <ProjectNotFound />
	}
	return (
		<MetricDetail
			orgSlug={orgSlug}
			projectSlug={projectSlug}
			projectId={project.id}
			metric={metric}
		/>
	)
}
