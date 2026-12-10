import { useQuery } from "@tanstack/react-query"
import { Link } from "@tanstack/react-router"
import { ArrowLeftIcon } from "lucide-react"
import { useMemo, useState } from "react"
import { DashboardPanel } from "@/components/dashboard-panel"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
import { PageHeader } from "@/components/page-header"
import { Badge } from "@/components/ui/badge"
import { Skeleton } from "@/components/ui/skeleton"
import { ResponsiveTable } from "@/components/responsive-table"
import { ApiError, errorMessage } from "@/lib/api-error"
import {
	defaultMetricAggregation,
	metricChartPanel,
	parseMetricKind,
} from "@/lib/metrics"
import { metricAggregationLabels } from "@/lib/panel-form"
import {
	metricCardinalityQuery,
	metricLabelsQuery,
} from "@/lib/queries/metrics"

const chartRanges = {
	"now-1h": "Last hour",
	"now-24h": "Last 24 hours",
	"now-7d": "Last 7 days",
}

type ChartRange = keyof typeof chartRanges

type MetricDetailProps = {
	orgSlug: string
	projectSlug: string
	projectId: string
	metric: string
}

/** One metric: a quick chart, then its labels with how many values and series each one has. */
export function MetricDetail({
	orgSlug,
	projectSlug,
	projectId,
	metric,
}: MetricDetailProps) {
	const locale = useLocale()
	const labels = useQuery(metricLabelsQuery(projectId, metric))
	const cardinality = useQuery(metricCardinalityQuery(projectId))
	const kind = parseMetricKind(labels.data?.kind)
	const [chosenAggregation, setAggregation] = useState<string>()
	const [range, setRange] = useState<ChartRange>("now-24h")
	const aggregationOptions = metricAggregationLabels(kind)
	const aggregation =
		chosenAggregation && chosenAggregation in aggregationOptions
			? (chosenAggregation as keyof typeof aggregationOptions)
			: defaultMetricAggregation(kind)
	const panel = useMemo(
		() => metricChartPanel(metric, aggregation),
		[metric, aggregation]
	)
	const timeRange = useMemo(() => ({ from: range, to: "now" }), [range])
	const usage = cardinality.data
	const overflowSince = usage?.top?.find(
		(entry) => entry.name === metric
	)?.overflowSince

	const notFound =
		labels.error instanceof ApiError && labels.error.status === 404

	return (
		<div className="flex flex-col gap-5">
			<Link
				className="flex w-fit items-center gap-1 text-sm text-muted-foreground hover:text-foreground max-md:min-h-10"
				to="/$orgSlug/$projectSlug/metrics"
				params={{ orgSlug, projectSlug }}
			>
				<ArrowLeftIcon className="size-3.5" />
				Metrics
			</Link>
			<div className="flex flex-wrap items-center gap-3">
				<PageHeader
					title={metric}
					description={
						labels.data?.seriesCount === undefined
							? undefined
							: `${labels.data.seriesCount.toLocaleString(locale)}${
									usage?.maxSeriesPerMetric
										? ` of ${usage.maxSeriesPerMetric.toLocaleString(locale)}`
										: ""
								} series`
					}
				/>
				{kind && <Badge variant="outline">{kind}</Badge>}
				{labels.data?.overflowing && (
					<Badge variant="destructive">
						Overflowing
						{overflowSince
							? ` since ${new Date(overflowSince).toLocaleDateString(locale)}`
							: ""}
					</Badge>
				)}
			</div>
			{labels.isPending && <Skeleton className="h-40 w-full" />}
			{labels.isError &&
				(notFound ? (
					<EmptyState title="Metric not found" />
				) : (
					<p role="alert" className="text-sm text-destructive">
						{errorMessage(labels.error)}
					</p>
				))}
			{labels.data && (
				<>
					<div className="flex flex-col gap-2">
						<div className="flex flex-wrap items-center gap-2">
							<OptionSelect
								aria-label="Aggregation"
								value={aggregation}
								onValueChange={setAggregation}
								options={aggregationOptions}
								className="w-full sm:w-40"
							/>
							<OptionSelect
								aria-label="Time range"
								value={range}
								onValueChange={setRange}
								options={chartRanges}
								className="w-full sm:w-40"
							/>
						</div>
						<div className="h-80">
							<DashboardPanel
								projectId={projectId}
								dashboardId="metrics"
								panel={panel}
								timeRange={timeRange}
								variableValues={{}}
								refetchIntervalMs={false}
								sharedCrosshair={false}
							/>
						</div>
					</div>
					<div className="flex flex-col gap-2">
						<h2 className="text-[13px] font-medium">Labels</h2>
						{(labels.data.keys ?? []).length === 0 ? (
							<p className="text-sm text-muted-foreground">
								This metric has no labels.
							</p>
						) : (
							<ResponsiveTable
								rows={labels.data.keys ?? []}
								rowKey={(label) => label.key!}
								columns={[
									{
										key: "label",
										header: "Label",
										primary: true,
										className: "font-medium",
										cell: (label) => label.key,
									},
									{
										key: "values",
										header: "Values",
										align: "right",
										className: "num",
										cell: (label) => label.valueCount?.toLocaleString(locale),
									},
									{
										key: "series",
										header: "Series",
										align: "right",
										className: "num",
										cell: (label) => label.seriesCount?.toLocaleString(locale),
									},
								]}
							/>
						)}
					</div>
				</>
			)}
		</div>
	)
}
