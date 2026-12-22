import { useIsFetching, useQuery } from "@tanstack/react-query"
import { getRouteApi } from "@tanstack/react-router"
import { useMemo, useState } from "react"
import { FormMessage } from "@/components/form-message"
import { DashboardPanel } from "@/components/dashboard-panel"
import { EmptyState } from "@/components/empty-state"
import { useLocale } from "@/components/locale-provider"
import { OptionSelect } from "@/components/option-select"
import { PageTitle } from "@/components/page-header"
import { PageToolbar } from "@/components/page-toolbar"
import { RefreshControl } from "@/components/refresh-control"
import { TimeRangePicker } from "@/components/time-range-picker"
import { useDashboardRefresh } from "@/hooks/use-dashboard-refresh"
import { useTimeAnchor } from "@/hooks/use-time-anchor"
import { refreshChoicesFor, refreshIntervalMs } from "@/lib/dashboards"
import { formatDate } from "@/lib/format"
import { queryKeys } from "@/lib/queries/keys"
import { rangeFromSearch } from "@/lib/time-range"
import { Badge } from "@/components/ui/badge"
import { Skeleton } from "@/components/ui/skeleton"
import { ResponsiveTable } from "@/components/responsive-table"
import { ApiError, errorMessage } from "@/lib/api-error"
import {
	defaultMetricAggregation,
	metricAggregationLabels,
	metricChartPanel,
	parseMetricKind,
} from "@/lib/metrics"
import {
	metricCardinalityQuery,
	metricLabelsQuery,
} from "@/lib/queries/metrics"

const metricRoute = getRouteApi("/_app/$orgSlug/$projectSlug/metrics/$metric")
const defaultRange = { from: "now-24h", to: "now" }
const scopeKey = "metrics"

type MetricDetailProps = {
	orgSlug: string
	projectSlug: string
	projectId: string
	metric: string
}

/** One metric: a quick chart, then its labels with how many values and series each one has. */
export function MetricDetail({ projectId, metric }: MetricDetailProps) {
	const locale = useLocale()
	const labels = useQuery(metricLabelsQuery(projectId, metric))
	const cardinality = useQuery(metricCardinalityQuery(projectId))
	const kind = parseMetricKind(labels.data?.kind)
	const [chosenAggregation, setAggregation] = useState<string>()
	const search = metricRoute.useSearch()
	const navigate = metricRoute.useNavigate()
	const [now] = useState(Date.now)
	const timeRange = useMemo(
		() => rangeFromSearch(search, defaultRange, new Date(now)),
		[search, now]
	)
	const refresh = search.refresh ?? "off"
	const panelsKey = useMemo(
		() => queryKeys.dashboardPanels(projectId, scopeKey),
		[projectId]
	)
	const loadingPanels = useIsFetching({ queryKey: panelsKey })
	const anchor = useTimeAnchor(now, [
		projectId,
		metric,
		timeRange.from,
		timeRange.to,
	])
	const refreshPanels = useDashboardRefresh(
		panelsKey,
		refreshIntervalMs(refresh),
		anchor
	)
	const changeSearch = (patch: Partial<typeof search>) =>
		void navigate({
			search: (previous) => ({ ...previous, ...patch }),
			replace: true,
		})
	const aggregationOptions = metricAggregationLabels(kind)
	const aggregation =
		chosenAggregation && chosenAggregation in aggregationOptions
			? (chosenAggregation as keyof typeof aggregationOptions)
			: defaultMetricAggregation(kind)
	const panel = useMemo(
		() => metricChartPanel(metric, aggregation),
		[metric, aggregation]
	)
	const usage = cardinality.data
	const overflowSince = usage?.top.find(
		(entry) => entry.name === metric
	)?.overflowSince

	const notFound =
		labels.error instanceof ApiError && labels.error.status === 404

	return (
		<div className="flex flex-col gap-5">
			<PageToolbar
				start={
					<div className="flex min-w-0 flex-wrap items-center gap-2">
						<PageTitle>{metric}</PageTitle>
						{kind && <Badge variant="outline">{kind}</Badge>}
						{labels.data?.overflowing && (
							<Badge variant="destructive">
								Overflowing
								{overflowSince
									? ` since ${formatDate(overflowSince, locale)}`
									: ""}
							</Badge>
						)}
					</div>
				}
			>
				<TimeRangePicker range={timeRange} onChange={changeSearch} />
				<RefreshControl
					interval={refresh}
					choices={refreshChoicesFor(refresh)}
					loading={loadingPanels > 0}
					onRefresh={refreshPanels}
					onIntervalChange={(next) => changeSearch({ refresh: next })}
				/>
			</PageToolbar>
			{labels.data && (
				<p className="text-muted-foreground">
					{labels.data.seriesCount.toLocaleString(locale)}
					{usage?.maxSeriesPerMetric
						? ` of ${usage.maxSeriesPerMetric.toLocaleString(locale)}`
						: ""}{" "}
					series
				</p>
			)}
			{labels.isPending && <Skeleton className="h-40 w-full" />}
			{labels.isError &&
				(notFound ? (
					<EmptyState title="Metric not found" />
				) : (
					<FormMessage message={errorMessage(labels.error)} />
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
						</div>
						<div className="h-80">
							<DashboardPanel
								projectId={projectId}
								scopeKey={scopeKey}
								anchor={anchor}
								panel={panel}
								timeRange={timeRange}
								variableValues={{}}
							/>
						</div>
					</div>
					<div className="flex flex-col gap-2">
						<h2 className="text-[13px] font-medium">Labels</h2>
						{labels.data.keys.length === 0 ? (
							<p className="text-sm text-muted-foreground">
								This metric has no labels.
							</p>
						) : (
							<ResponsiveTable
								rows={labels.data.keys}
								rowKey={(label) => label.key}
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
										cell: (label) => label.valueCount.toLocaleString(locale),
									},
									{
										key: "series",
										header: "Series",
										align: "right",
										className: "num",
										cell: (label) => label.seriesCount.toLocaleString(locale),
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
