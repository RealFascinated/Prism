import { useQuery } from "@tanstack/react-query"
import { Link } from "@tanstack/react-router"
import { FormMessage } from "@/components/form-message"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { PageHeader } from "@/components/page-header"
import { ResponsiveTable } from "@/components/responsive-table"
import { Badge } from "@/components/ui/badge"
import { Skeleton } from "@/components/ui/skeleton"
import { errorMessage } from "@/lib/api-error"
import { metricCardinalityQuery, metricsQuery } from "@/lib/queries/metrics"
import { Timestamp } from "@/components/timestamp"

type MetricListProps = {
	orgSlug: string
	projectSlug: string
	projectId: string
}

/** Every metric the project has reported, with its kind, series count and last report. */
export function MetricList({
	orgSlug,
	projectSlug,
	projectId,
}: MetricListProps) {
	const locale = useLocale()
	const metrics = useQuery(metricsQuery(projectId, "", 1000))
	const cardinality = useQuery(metricCardinalityQuery(projectId))
	const usage = cardinality.data
	const description =
		usage?.projectSeries !== undefined && usage.maxSeriesPerProject
			? `${usage.projectSeries.toLocaleString(locale)} of ${usage.maxSeriesPerProject.toLocaleString(locale)} series used`
			: "Counters, gauges and histograms your project reports."

	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Metrics" description={description} />
			{metrics.isPending && <Skeleton className="h-40 w-full" />}
			{metrics.isError && <FormMessage message={errorMessage(metrics.error)} />}
			{metrics.data?.length === 0 && (
				<EmptyState
					title="No metrics yet"
					description="Metrics show up here once your app reports them."
				/>
			)}
			{metrics.data && metrics.data.length > 0 && (
				<ResponsiveTable
					rows={metrics.data}
					rowKey={(metric) => metric.name!}
					columns={[
						{
							key: "name",
							header: "Name",
							primary: true,
							className: "font-medium",
							cell: (metric) => (
								<Link
									className="inline-flex items-center hover:underline max-md:min-h-10"
									to="/$orgSlug/$projectSlug/metrics/$metric"
									params={{ orgSlug, projectSlug, metric: metric.name! }}
								>
									{metric.name}
								</Link>
							),
						},
						{
							key: "kind",
							header: "Kind",
							cell: (metric) => <Badge variant="outline">{metric.kind}</Badge>,
						},
						{
							key: "series",
							header: "Series",
							align: "right",
							className: "num",
							cell: (metric) => (
								<>
									{metric.seriesCount?.toLocaleString(locale)}
									{metric.overflowing && (
										<Badge variant="destructive" className="ml-2">
											Overflowing
										</Badge>
									)}
								</>
							),
						},
						{
							key: "lastSeen",
							header: "Last seen",
							className: "text-muted-foreground",
							cell: (metric) =>
								metric.lastSeen ? (
									<Timestamp value={metric.lastSeen} />
								) : (
									"Never"
								),
						},
					]}
				/>
			)}
		</div>
	)
}
