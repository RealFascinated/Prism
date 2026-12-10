import { useQuery } from "@tanstack/react-query"
import { Link } from "@tanstack/react-router"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { PageHeader } from "@/components/page-header"
import { Badge } from "@/components/ui/badge"
import { Skeleton } from "@/components/ui/skeleton"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { errorMessage } from "@/lib/api-error"
import { formatDateTime } from "@/lib/format"
import { metricCardinalityQuery, metricsQuery } from "@/lib/queries/metrics"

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
	const metrics = useQuery(metricsQuery(projectId, "", 500))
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
			{metrics.isError && (
				<p role="alert" className="text-sm text-destructive">
					{errorMessage(metrics.error)}
				</p>
			)}
			{metrics.data?.length === 0 && (
				<EmptyState
					title="No metrics yet"
					description="Metrics show up here once your app reports them."
				/>
			)}
			{metrics.data && metrics.data.length > 0 && (
				<div className="overflow-hidden rounded-lg border bg-card">
					<Table>
						<TableHeader>
							<TableRow>
								<TableHead>Name</TableHead>
								<TableHead>Kind</TableHead>
								<TableHead className="text-right">Series</TableHead>
								<TableHead>Last seen</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{metrics.data.map((metric) => (
								<TableRow key={metric.name}>
									<TableCell className="font-medium">
										<Link
											className="hover:underline"
											to="/$orgSlug/$projectSlug/metrics/$metric"
											params={{ orgSlug, projectSlug, metric: metric.name! }}
										>
											{metric.name}
										</Link>
									</TableCell>
									<TableCell>
										<Badge variant="outline">{metric.kind}</Badge>
									</TableCell>
									<TableCell className="text-right num">
										{metric.seriesCount?.toLocaleString(locale)}
										{metric.overflowing && (
											<Badge variant="destructive" className="ml-2">
												Overflowing
											</Badge>
										)}
									</TableCell>
									<TableCell className="text-muted-foreground">
										{metric.lastSeen
											? formatDateTime(metric.lastSeen, locale)
											: "Never"}
									</TableCell>
								</TableRow>
							))}
						</TableBody>
					</Table>
				</div>
			)}
		</div>
	)
}
