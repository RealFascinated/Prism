import { createFileRoute } from "@tanstack/react-router"
import { MetricDetail } from "@/components/metric-detail"
import { ProjectGate } from "@/components/project-gate"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/metrics/$metric"
)({
	staticData: { fullWidth: true },
	head: ({ params }) => ({ meta: [{ title: `${params.metric} · Prism` }] }),
	component: MetricPage,
})

function MetricPage() {
	const { orgSlug, projectSlug, metric } = Route.useParams()
	return (
		<ProjectGate orgSlug={orgSlug} projectSlug={projectSlug}>
			{({ project }) => (
				<MetricDetail
					orgSlug={orgSlug}
					projectSlug={projectSlug}
					projectId={project.id}
					metric={metric}
				/>
			)}
		</ProjectGate>
	)
}
