import { Link, createFileRoute, notFound } from "@tanstack/react-router"
import { EntityNotFound } from "@/components/shared/empty-state"
import { ApiError } from "@/lib/http/api-error"
import { dashboardSearchSchema } from "@/lib/queries/dashboard/dashboard-page"
import { metricLabelsQuery } from "@/lib/queries/metrics"
import { MetricDetail } from "@/components/metrics/metric-detail"
import { ProjectNotFound } from "@/components/shell/project-not-found"
import { pageTitle } from "@/lib/page-title"
import { useProject } from "@/lib/project/use-project"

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
	return <MetricDetail projectId={project.id} metric={metric} />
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
