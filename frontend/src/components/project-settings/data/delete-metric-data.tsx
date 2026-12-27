import { useQuery, useQueryClient } from "@tanstack/react-query"
import { useState } from "react"
import { toast } from "sonner"
import type { components } from "@/api/schema"
import { ConfirmDialog } from "@/components/shared/confirm-dialog"
import { FormMessage } from "@/components/shared/form-message"
import { useLocale } from "@/components/providers/locale-provider"
import { OptionSelect } from "@/components/shared/option-select"
import { Card } from "@/components/ui/card"
import { Button } from "@/components/ui/button"
import { Input } from "@/components/ui/input"
import { Label } from "@/components/ui/label"
import { api } from "@/lib/http/api"
import { errorMessage } from "@/lib/http/api-error"
import { requireOk } from "@/lib/http/api-request"
import { queryKeys } from "@/lib/queries/keys"
import {
	metricLabelsQuery,
	metricLabelValuesQuery,
	metricsQuery,
} from "@/lib/queries/metrics"
import { metricDataPreviewQuery } from "@/lib/queries/workspace/settings"
import { useDebounced } from "@/lib/panels/registry"
import {
	isCustomRangeEmpty,
	isLabelFilterReady,
} from "@/components/project-settings/data/metric-data-selection"

type MetricDataSelection = components["schemas"]["MetricDataSelection"]
type Range = "hour" | "day" | "custom" | "all"

const ranges: { value: Range; label: string }[] = [
	{ value: "hour", label: "Last hour" },
	{ value: "day", label: "Last 24 hours" },
	{ value: "custom", label: "Custom" },
	{ value: "all", label: "All time" },
]

const hourMilliseconds = 60 * 60 * 1000
const allLabels = "__all__"

/** A datetime-local value read as UTC, or undefined when empty. */
function utcInstant(value: string) {
	return value ? new Date(`${value}:00Z`).toISOString() : undefined
}

type DeleteMetricDataProps = {
	projectId: string
	canEdit: boolean
}

function pointCount(points: number, locale: string) {
	return `${points.toLocaleString(locale)} ${points === 1 ? "point" : "points"}`
}

export function DeleteMetricData({
	projectId,
	canEdit,
}: DeleteMetricDataProps) {
	const locale = useLocale()
	const queryClient = useQueryClient()
	const metrics = useQuery(metricsQuery(projectId))
	const [metricChoice, setMetricChoice] = useState("")
	const [range, setRange] = useState<Range>("day")
	const [customFrom, setCustomFrom] = useState("")
	const [customTo, setCustomTo] = useState("")
	const [labelKey, setLabelKey] = useState(allLabels)
	const [labelValue, setLabelValue] = useState("")
	const [confirmOpen, setConfirmOpen] = useState(false)

	const metricNames = (metrics.data ?? []).map((metric) => metric.name)
	const metric = metricNames.includes(metricChoice)
		? metricChoice
		: (metricNames[0] ?? "")
	const labels = useQuery({
		...metricLabelsQuery(projectId, metric),
		enabled: !!metric,
	})
	const labelKeys = (labels.data?.keys ?? [])
		.map((entry) => entry.key)
		.filter((key) => key !== "__overflow__")
	const activeKey = labelKeys.includes(labelKey) ? labelKey : allLabels
	const labelValues = useQuery({
		...metricLabelValuesQuery(projectId, metric, activeKey),
		enabled: !!metric && activeKey !== allLabels,
	})
	const valueNames = (labelValues.data ?? []).map((entry) => entry.value)
	const activeValue = valueNames.includes(labelValue)
		? labelValue
		: (valueNames[0] ?? "")
	const labelFilterReady = isLabelFilterReady({
		labelChosen: activeKey !== allLabels,
		valuesLoaded: labelValues.isSuccess,
		value: activeValue,
	})

	function buildSelection(): MetricDataSelection {
		const now = Date.now()
		let from: string | undefined
		let to: string | undefined
		if (range === "hour" || range === "day") {
			const minute = Math.floor(now / 60_000) * 60_000
			from = new Date(
				minute - (range === "hour" ? 1 : 24) * hourMilliseconds
			).toISOString()
		} else if (range === "custom") {
			from = utcInstant(customFrom)
			to = utcInstant(customTo)
		}
		return {
			metric,
			from,
			to,
			labels:
				activeKey !== allLabels && activeValue
					? { [activeKey]: activeValue }
					: undefined,
		}
	}

	const selection = buildSelection()
	const customRangeEmpty =
		range === "custom" && isCustomRangeEmpty(customFrom, customTo)
	const rangeInvalid =
		customRangeEmpty ||
		(!!selection.from && !!selection.to && selection.from >= selection.to)
	const settled = useDebounced(JSON.stringify(selection), 400)
	const preview = useQuery({
		...metricDataPreviewQuery(
			projectId,
			JSON.parse(settled) as MetricDataSelection
		),
		enabled: !!metric && !rangeInvalid && labelFilterReady,
	})
	const settling = settled !== JSON.stringify(selection) || preview.isFetching
	const points = preview.data?.points ?? 0

	let previewText = "Counting points…"
	if (customRangeEmpty) {
		previewText = "Choose a start or end time for the custom range."
	} else if (rangeInvalid) {
		previewText = "Choose a start time before the end time."
	} else if (!labelFilterReady) {
		previewText = labelValues.isError
			? "Label values couldn't be loaded."
			: labelValues.isSuccess
				? "This label has no values."
				: "Loading label values…"
	} else if (preview.isError) {
		previewText = errorMessage(preview.error)
	} else if (preview.data && !settling) {
		previewText =
			points === 0
				? "No matching points"
				: `${pointCount(points, locale)} will be deleted`
	}

	async function deleteData() {
		requireOk(
			await api.DELETE("/api/v1/projects/{projectId}/metrics/data", {
				params: { path: { projectId } },
				body: buildSelection(),
			})
		)
		await queryClient.invalidateQueries({
			queryKey: queryKeys.projectMetrics(projectId),
		})
		toast.success(`${pointCount(points, locale)} deleted.`)
	}

	if (metrics.isSuccess && metricNames.length === 0) {
		return (
			<p className="text-muted-foreground">This project has no metrics yet.</p>
		)
	}

	return (
		<Card className="px-4">
			{metrics.isError && <FormMessage message={errorMessage(metrics.error)} />}
			<div className="grid gap-4 sm:grid-cols-2">
				<div className="flex flex-col gap-1.5">
					<Label htmlFor="delete-data-metric">Metric</Label>
					<OptionSelect
						id="delete-data-metric"
						value={metric}
						onValueChange={setMetricChoice}
						options={Object.fromEntries(
							metricNames.map((name) => [name, name])
						)}
					/>
				</div>
				<div className="flex flex-col gap-1.5">
					<Label htmlFor="delete-data-label">
						Label filter{" "}
						<span className="font-normal text-muted-foreground">
							(optional)
						</span>
					</Label>
					<div className="flex gap-2">
						<OptionSelect
							id="delete-data-label"
							value={activeKey}
							onValueChange={setLabelKey}
							options={{
								[allLabels]: "All labels",
								...Object.fromEntries(labelKeys.map((key) => [key, key])),
							}}
							className="min-w-0 flex-1"
						/>
						{activeKey !== allLabels && valueNames.length > 0 && (
							<OptionSelect
								aria-label="Label value"
								value={activeValue}
								onValueChange={setLabelValue}
								options={Object.fromEntries(
									valueNames.map((name) => [name, name])
								)}
								className="min-w-0 flex-1"
							/>
						)}
					</div>
					{labelValues.isError && (
						<div className="flex flex-wrap items-center gap-2">
							<FormMessage message={errorMessage(labelValues.error)} />
							<Button
								size="sm"
								variant="outline"
								onClick={() => void labelValues.refetch()}
							>
								Try again
							</Button>
						</div>
					)}
				</div>
			</div>
			<div className="flex flex-col gap-1.5">
				<span className="text-sm font-medium">Time range</span>
				<div
					className="flex flex-wrap gap-2"
					role="group"
					aria-label="Time range"
				>
					{ranges.map((item) => (
						<Button
							key={item.value}
							size="sm"
							variant={range === item.value ? "default" : "outline"}
							aria-pressed={range === item.value}
							onClick={() => setRange(item.value)}
						>
							{item.label}
						</Button>
					))}
				</div>
			</div>
			{range === "custom" && (
				<div className="grid gap-4 sm:grid-cols-2">
					<div className="flex flex-col gap-1.5">
						<Label htmlFor="delete-data-from">
							From{" "}
							<span className="font-normal text-muted-foreground">UTC</span>
						</Label>
						<Input
							id="delete-data-from"
							type="datetime-local"
							value={customFrom}
							onChange={(event) => setCustomFrom(event.target.value)}
						/>
					</div>
					<div className="flex flex-col gap-1.5">
						<Label htmlFor="delete-data-to">
							To <span className="font-normal text-muted-foreground">UTC</span>
						</Label>
						<Input
							id="delete-data-to"
							type="datetime-local"
							value={customTo}
							onChange={(event) => setCustomTo(event.target.value)}
						/>
					</div>
				</div>
			)}
			<div className="flex flex-wrap items-center justify-between gap-3 border-t pt-4">
				<output className="font-medium" aria-live="polite">
					{previewText}
				</output>
				<Button
					variant="destructive"
					disabled={
						!canEdit ||
						!metric ||
						rangeInvalid ||
						!labelFilterReady ||
						settling ||
						points === 0
					}
					onClick={() => setConfirmOpen(true)}
				>
					Delete points
				</Button>
			</div>
			<ConfirmDialog
				open={confirmOpen}
				onOpenChange={setConfirmOpen}
				title="Delete matching points?"
				description={`This permanently deletes ${pointCount(points, locale)} from ${metric}. It cannot be undone.`}
				confirmLabel="Delete points"
				confirmText={metric}
				destructive
				onConfirm={deleteData}
			/>
		</Card>
	)
}
