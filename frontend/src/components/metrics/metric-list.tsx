import { useQuery } from "@tanstack/react-query"
import { useId, useState } from "react"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { useDebounced } from "@/lib/panels/registry"
import { Link } from "@tanstack/react-router"
import { FormMessage } from "@/components/shared/form-message"
import { EmptyState } from "@/components/shared/empty-state"
import { useLocale } from "@/components/providers/locale-provider"
import { PageHeader } from "@/components/shell/page-header"
import { ResponsiveTable } from "@/components/shared/responsive-table"
import { Badge } from "@/components/ui/badge"
import { Skeleton } from "@/components/ui/skeleton"
import { errorMessage } from "@/lib/http/api-error"
import { metricCardinalityQuery, metricsQuery } from "@/lib/queries/metrics"
import { Timestamp } from "@/components/shared/timestamp"

const resultLimit = 1000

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
	const searchId = useId()
	const [search, setSearch] = useState("")
	const prefix = useDebounced(search.trim(), 250)
	const metrics = useQuery(metricsQuery(projectId, prefix, resultLimit))
	const cardinality = useQuery(metricCardinalityQuery(projectId))
	const usage = cardinality.data
	const description =
		usage?.projectSeries !== undefined && usage.maxSeriesPerProject
			? `${usage.projectSeries.toLocaleString(locale)} of ${usage.maxSeriesPerProject.toLocaleString(locale)} series used`
			: "Counters, gauges and histograms your project reports."

	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Metrics" description={description} />
			<div className="flex w-full flex-col gap-1.5 sm:max-w-xs">
				<Label htmlFor={searchId}>Search metric names</Label>
				<Input
					id={searchId}
					type="search"
					value={search}
					onChange={(event) => setSearch(event.target.value)}
				/>
			</div>
			{metrics.data?.length === resultLimit && (
				<p className="text-sm text-muted-foreground">
					Showing up to {resultLimit.toLocaleString(locale)} metrics. Search by
					the start of a name to narrow the list.
				</p>
			)}
			{metrics.isPending && <Skeleton className="h-40 w-full" />}
			{metrics.isError && (
				<div className="flex flex-col items-start gap-2">
					<FormMessage message={errorMessage(metrics.error)} />
					<Button variant="outline" onClick={() => void metrics.refetch()}>
						Retry
					</Button>
				</div>
			)}
			{metrics.data?.length === 0 && (
				<EmptyState
					title={prefix ? "No matching metrics" : "No metrics yet"}
					description={
						prefix
							? "Try a different name."
							: "Metrics show up here once your app reports them."
					}
				/>
			)}
			{metrics.data && metrics.data.length > 0 && (
				<ResponsiveTable
					rows={metrics.data}
					rowKey={(metric) => metric.name}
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
									params={{ orgSlug, projectSlug, metric: metric.name }}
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
									{metric.seriesCount.toLocaleString(locale)}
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
