import { createFileRoute } from "@tanstack/react-router"
import { MetricList } from "@/components/metric-list"
import { ProjectGate } from "@/components/project-gate"

export const Route = createFileRoute("/_app/$orgSlug/$projectSlug/metrics/")({
	staticData: { fullWidth: true },
	head: () => ({ meta: [{ title: "Metrics · Prism" }] }),
	component: MetricsPage,
})

function MetricsPage() {
	const { orgSlug, projectSlug } = Route.useParams()
	return (
		<ProjectGate orgSlug={orgSlug} projectSlug={projectSlug}>
			{({ project }) => (
				<MetricList
					orgSlug={orgSlug}
					projectSlug={projectSlug}
					projectId={project.id}
				/>
			)}
		</ProjectGate>
	)
}
