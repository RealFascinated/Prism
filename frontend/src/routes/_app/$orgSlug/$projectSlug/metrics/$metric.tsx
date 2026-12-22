import { Link, createFileRoute, notFound } from "@tanstack/react-router"
import { EntityNotFound } from "@/components/empty-state"
import { ApiError } from "@/lib/api-error"
import { dashboardSearchSchema } from "@/lib/queries/dashboard-page"
import { metricLabelsQuery } from "@/lib/queries/metrics"
import { MetricDetail } from "@/components/metric-detail"
import { ProjectNotFound } from "@/components/project-not-found"
import { pageTitle } from "@/lib/page-title"
import { useProject } from "@/lib/use-project"

export const Route = createFileRoute(
	"/_app/$orgSlug/$projectSlug/metrics/$metric"
)({
	validateSearch: dashboardSearchSchema,
	staticData: { fullWidth: true },
	head: ({ params }) => ({ meta: [{ title: pageTitle(params.metric) }] }),
	loader: async ({ context, params }) => {
		try {
			await context.queryClient.ensureQueryData(
				metricLabelsQuery(context.project.id, params.metric)
			)
		} catch (error) {
			if (error instanceof ApiError && error.status === 404) {
				throw notFound()
			}
		}
	},
	notFoundComponent: MetricNotFound,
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

function MetricNotFound() {
	const { orgSlug, projectSlug } = Route.useParams()
	return (
		<EntityNotFound
			title="Metric not found"
			back={
				<Link
					to="/$orgSlug/$projectSlug/metrics"
					params={{ orgSlug, projectSlug }}
				/>
			}
			label="Back to metrics"
		/>
	)
}
