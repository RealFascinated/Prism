import { zodResolver } from "@hookform/resolvers/zod"
import { PlusIcon, XIcon } from "lucide-react"
import { useEffect, useMemo, useState } from "react"
import { useQuery } from "@tanstack/react-query"
import { Controller, useForm, useWatch } from "react-hook-form"
import { ActorFields } from "@/components/panel-editor/actor-fields"
import { DashboardPanel } from "@/components/panels/dashboard-panel"
import { SeriesNameField } from "@/components/panel-editor/series-name-field"
import { AxisFields } from "@/components/panel-editor/axis-fields"
import { FormatFields } from "@/components/panel-editor/format-fields"
import { DisplayFields } from "@/components/panel-editor/display-fields"
import { ThresholdFields } from "@/components/panel-editor/threshold-fields"
import { FilterFields } from "@/components/panel-editor/filter-fields"
import { OptionSelect } from "@/components/shared/option-select"
import { LegendField } from "@/components/panel-editor/legend-field"
import { SmoothField } from "@/components/panel-editor/smooth-field"
import {
	ColorScaleField,
	HeatmapFields,
} from "@/components/panel-editor/heatmap-fields"
import { PieFields } from "@/components/panel-editor/pie-fields"
import { PanelTypePicker } from "@/components/panel-editor/panel-type-picker"
import {
	ActorKindSelect,
	EventNameInput,
	MetricNameInput,
	PropertyInput,
} from "@/components/panel-editor/registry-inputs"
import { SourcePicker } from "@/components/panel-editor/source-picker"
import { TableFields } from "@/components/panel-editor/table-fields"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import {
	Sheet,
	SheetContent,
	SheetDescription,
	SheetFooter,
	SheetHeader,
	SheetTitle,
} from "@/components/ui/sheet"
import {
	defaultStatReduction,
	hasLegend,
	type DataPanel as PanelDefinition,
	type StatReduction,
} from "@/lib/dashboard/dashboards"
import {
	acceptsProperty,
	aggregationLabels,
	requiresProperty,
	singleValueAggregationLabels,
	timeSeriesAggregationLabels,
} from "@/lib/panels/aggregations"
import {
	actorIntervals,
	actorMeasureLabels,
	defaultActorMeasure,
	formatAfterActorMeasureChange,
	isWholeRangeFamily,
	singleActorFamily,
} from "@/lib/panels/actor-measures"
import { actorKindsQuery } from "@/lib/queries/actors"
import {
	defaultMetricAggregation,
	metricAggregationLabels,
	parseMetricKind,
} from "@/lib/panels/metrics"
import {
	defaultFormatChoice,
	formToPanelChanges,
	intervalLabels,
	isChart,
	maxFilters,
	maxGroupBy,
	maxRowLimit,
	newMetric,
	formReadsActorId,
	type PanelFormValues,
	panelFormSchema,
	panelSources,
	panelToForm,
	reconcileAggregations,
	switchSource,
	minIntervalLabels,
	ratePerLabels,
	seriesModeLabels,
	statReductionLabels,
} from "@/lib/panels/panel-form"
import {
	useDebounced,
	useDefaultActorKind,
	useMetricKind,
} from "@/lib/panels/registry"
import { statReduceProblem } from "@/lib/panels/stat"
import type { TimeRange } from "@/lib/format/time-range"

type PanelEditorSheetProps = {
	projectId: string
	dashboardId: string
	panel: PanelDefinition | undefined
	timeRange: TimeRange
	variableNames: string[]
	variableValues: Record<string, string>
	onApply: (id: string, changes: ReturnType<typeof formToPanelChanges>) => void
	onClose: () => void
}

/** Edits one panel in a side sheet with a live preview; nothing changes until Apply. */
export function PanelEditorSheet({
	panel,
	onClose,
	...rest
}: PanelEditorSheetProps) {
	return (
		<Sheet open={!!panel} onOpenChange={(open) => !open && onClose()}>
			<SheetContent className="data-[side=right]:sm:max-w-4xl">
				{panel && (
					<PanelEditorForm
						key={panel.id}
						panel={panel}
						onClose={onClose}
						{...rest}
					/>
				)}
			</SheetContent>
		</Sheet>
	)
}

type PanelEditorFormProps = Omit<PanelEditorSheetProps, "panel"> & {
	panel: PanelDefinition
}

function PanelEditorForm({
	projectId,
	dashboardId,
	panel,
	timeRange,
	variableNames,
	variableValues,
	onApply,
	onClose,
}: PanelEditorFormProps) {
	const form = useForm<PanelFormValues>({
		resolver: zodResolver(panelFormSchema),
		defaultValues: panelToForm(panel),
	})
	const { errors } = form.formState
	const values = useWatch({ control: form.control })
	const settled = useDebounced(values, 500)

	const [preview, setPreview] = useState<PanelDefinition>(panel)
	const [previewStale, setPreviewStale] = useState(false)
	useEffect(() => {
		const parsed = panelFormSchema.safeParse(settled)
		setPreviewStale(!parsed.success)
		if (parsed.success) {
			setPreview({ ...panel, ...formToPanelChanges(parsed.data, panel.query) })
		}
	}, [settled, panel])

	const aggregation = values.aggregation ?? "count"
	const isActors = values.source === "actors"
	const actorKinds = useQuery(actorKindsQuery(projectId))
	const chosenActorKind = actorKinds.data?.find(
		(kind) => kind.kind === values.actorKind
	)
	const sourceChoices = (
		actorKinds.data?.length || isActors
			? panelSources
			: panelSources.filter((source) => source !== "actors")
	) as PanelFormValues["source"][]
	const allowedReductions = useMemo(
		() =>
			Object.fromEntries(
				Object.entries(statReductionLabels).filter(
					([reduction]) =>
						statReduceProblem(
							{ aggregation, inner: panel.query.inner },
							reduction as StatReduction
						) === null
				)
			) as Record<StatReduction, string>,
		[aggregation, panel.query.inner]
	)
	const chosenReduce = values.reduce
	const setValue = form.setValue
	useEffect(() => {
		if (chosenReduce && !(chosenReduce in allowedReductions)) {
			setValue("reduce", defaultStatReduction)
		}
	}, [chosenReduce, allowedReductions, setValue])
	const isMetrics = values.source === "metrics"
	const metricName = values.metric?.trim() ?? ""
	const metricKind = parseMetricKind(
		useMetricKind(projectId, isMetrics ? metricName : "")
	)
	const chosenAggregation = values.aggregation
	const chosenColumns = values.metrics
	useEffect(() => {
		const fixed = reconcileAggregations(
			{
				source: isMetrics ? "metrics" : "events",
				aggregation: chosenAggregation ?? "count",
				metrics: (chosenColumns ?? []) as PanelFormValues["metrics"],
			},
			metricKind
		)
		if (fixed) {
			setValue("aggregation", fixed.aggregation)
			setValue("metrics", fixed.metrics)
		}
	}, [isMetrics, metricKind, chosenAggregation, chosenColumns, setValue])
	const labelMetric = isMetrics ? metricName : undefined
	const isTable = values.type === "table"
	const isUsage = panel.query.source === "usage"
	const isMulti = values.type === "timeseries" && !!values.multiSeries
	const showsColumns = isTable || isMulti
	const isPie = values.type === "pie"
	const isHeatmap = values.type === "heatmap"
	const maxGroups = isPie ? 1 : maxGroupBy
	const filterCount =
		(values.filters?.length ?? 0) + (values.cohortFilters?.length ?? 0)
	const eventName = values.eventName?.trim() || undefined
	const readsActorId = formReadsActorId(values as PanelFormValues)
	const actorFamily = isActors
		? singleActorFamily(
				values.type === "table" ||
					(values.type === "timeseries" && !!values.multiSeries)
					? (values.metrics ?? []).map((column) => column.aggregation)
					: [values.aggregation]
			)
		: undefined
	useDefaultActorKind(projectId, values.actorKind ?? "", (kind) =>
		setValue("actorKind", kind)
	)
	const aggregationMenu: Record<string, string> = isMetrics
		? metricAggregationLabels(metricKind)
		: isActors
			? actorMeasureLabels
			: values.type === "stat" || values.type === "pie"
				? singleValueAggregationLabels
				: timeSeriesAggregationLabels
	const previewPanel = useMemo(() => ({ ...preview, id: "preview" }), [preview])

	return (
		<form
			noValidate
			className="flex min-h-0 flex-1 flex-col"
			onSubmit={form.handleSubmit((submitted) => {
				onApply(panel.id, formToPanelChanges(submitted, panel.query))
				onClose()
			})}
		>
			<SheetHeader>
				<SheetTitle>Edit panel</SheetTitle>
				<SheetDescription>
					Changes apply to the dashboard when you press Apply, and are saved
					with Save.
				</SheetDescription>
			</SheetHeader>
			<div className="grid min-h-0 flex-1 gap-6 overflow-y-auto px-4 pb-4 lg:grid-cols-2">
				<FieldGroup>
					<Field data-invalid={!!errors.title}>
						<FieldLabel htmlFor="panel-title">Title</FieldLabel>
						<Input
							id="panel-title"
							autoComplete="off"
							aria-invalid={!!errors.title}
							{...form.register("title")}
						/>
						<FieldError errors={[errors.title]} />
					</Field>
					<Field data-invalid={!!errors.description}>
						<FieldLabel htmlFor="panel-description">
							Description (optional)
						</FieldLabel>
						<Textarea
							id="panel-description"
							aria-describedby={
								errors.description ? "panel-description-error" : undefined
							}
							rows={2}
							aria-invalid={!!errors.description}
							{...form.register("description")}
						/>
						<FieldError
							id="panel-description-error"
							errors={[errors.description]}
						/>
					</Field>
					<Field>
						<FieldLabel>Type</FieldLabel>
						<Controller
							control={form.control}
							name="type"
							render={({ field }) => (
								<PanelTypePicker
									value={field.value}
									onValueChange={(next) => {
										if (next === "heatmap" && !isMetrics) {
											form.reset({
												...form.getValues(),
												...switchSource(form.getValues(), "metrics"),
												type: next,
											})
										} else {
											field.onChange(next)
										}
									}}
								/>
							)}
						/>
					</Field>
					{!isHeatmap && (
						<Field>
							<FieldLabel>Source</FieldLabel>
							<SourcePicker
								value={values.source ?? "events"}
								sources={sourceChoices}
								onValueChange={(next) =>
									form.reset({
										...form.getValues(),
										...switchSource(form.getValues(), next),
									})
								}
							/>
						</Field>
					)}
					{isMetrics && (
						<Field data-invalid={!!errors.metric}>
							<FieldLabel htmlFor="panel-metric">Metric</FieldLabel>
							<Controller
								control={form.control}
								name="metric"
								render={({ field }) => (
									<MetricNameInput
										id="panel-metric"
										projectId={projectId}
										value={field.value}
										onValueChange={field.onChange}
										invalid={!!errors.metric}
										placeholder="Choose a metric"
									/>
								)}
							/>
							{isHeatmap ? (
								<FieldDescription>
									{metricKind && metricKind !== "histogram"
										? `A ${metricKind}. A heatmap needs a histogram.`
										: "Choose a histogram."}
								</FieldDescription>
							) : (
								metricKind && (
									<FieldDescription>
										A {metricKind}. Only aggregations that fit it are offered.
									</FieldDescription>
								)
							)}
							<FieldError errors={[errors.metric]} />
						</Field>
					)}
					{!isMetrics && !isActors && (
						<Field data-invalid={!!errors.eventName}>
							<FieldLabel htmlFor="panel-event">Event</FieldLabel>
							<Controller
								control={form.control}
								name="eventName"
								render={({ field }) => (
									<EventNameInput
										id="panel-event"
										projectId={projectId}
										value={field.value}
										onValueChange={field.onChange}
										invalid={!!errors.eventName}
										placeholder="All events"
									/>
								)}
							/>
							<FieldDescription>
								Leave empty to include every event.
							</FieldDescription>
							<FieldError errors={[errors.eventName]} />
						</Field>
					)}
					{values.type === "timeseries" && !isUsage && (
						<Field>
							<FieldLabel htmlFor="panel-series-mode">Series</FieldLabel>
							<OptionSelect
								id="panel-series-mode"
								value={isMulti ? "several" : "single"}
								onValueChange={(mode) => {
									const several = mode === "several"
									setValue("multiSeries", several, { shouldDirty: true })
									if (several && (values.metrics?.length ?? 0) === 0) {
										setValue(
											"metrics",
											[
												newMetric(
													isMetrics
														? defaultMetricAggregation(metricKind)
														: (values.aggregation ?? "count"),
													values.groupBy ?? []
												),
											],
											{ shouldDirty: true }
										)
									}
								}}
								options={seriesModeLabels}
								className="w-full"
							/>
						</Field>
					)}
					{isHeatmap ? (
						<HeatmapFields control={form.control} errors={errors} />
					) : showsColumns ? (
						<TableFields
							control={form.control}
							setValue={form.setValue}
							errors={errors}
							values={values}
							projectId={projectId}
							eventName={eventName}
							aggregationOptions={
								isMetrics
									? metricAggregationLabels(metricKind)
									: isActors
										? actorMeasureLabels
										: isMulti
											? timeSeriesAggregationLabels
											: aggregationLabels
							}
							newColumnAggregation={
								isMetrics
									? defaultMetricAggregation(metricKind)
									: isActors
										? defaultActorMeasure
										: "count"
							}
							columnsReadProperty={!isMetrics && !isActors}
							noun={isMulti ? "Series" : "Column"}
							tableOptions={isTable}
						/>
					) : (
						<>
							<Field>
								<FieldLabel htmlFor="panel-aggregation">Aggregation</FieldLabel>
								<Controller
									control={form.control}
									name="aggregation"
									render={({ field }) => (
										<OptionSelect
											id="panel-aggregation"
											value={field.value}
											onValueChange={(next) => {
												if (isActors) {
													form.setValue(
														"format",
														formatAfterActorMeasureChange(
															values.format ?? defaultFormatChoice,
															values.aggregation,
															next,
															defaultFormatChoice
														)
													)
												}
												field.onChange(next)
											}}
											options={aggregationMenu}
											className="w-full"
										/>
									)}
								/>
							</Field>
							{aggregation === "rate" && (
								<Field>
									<FieldLabel htmlFor="panel-per">Per</FieldLabel>
									<Controller
										control={form.control}
										name="per"
										render={({ field }) => (
											<OptionSelect
												id="panel-per"
												value={field.value}
												onValueChange={field.onChange}
												options={ratePerLabels}
												className="w-full"
											/>
										)}
									/>
								</Field>
							)}
							{!isMetrics && acceptsProperty(aggregation) && (
								<Field data-invalid={!!errors.property}>
									<FieldLabel htmlFor="panel-property">Property</FieldLabel>
									<Controller
										control={form.control}
										name="property"
										render={({ field }) => (
											<PropertyInput
												id="panel-property"
												projectId={projectId}
												eventName={eventName}
												value={field.value}
												onValueChange={field.onChange}
												invalid={!!errors.property}
												placeholder={
													requiresProperty(aggregation)
														? "Choose a property"
														: "Event value"
												}
											/>
										)}
									/>
									<FieldDescription>
										{requiresProperty(aggregation)
											? "The property to count unique values of."
											: "The number to aggregate. Leave empty to use the event value."}
									</FieldDescription>
									<FieldError errors={[errors.property]} />
								</Field>
							)}
						</>
					)}
					{!isHeatmap && (
						<Field data-invalid={!!errors.groupBy}>
							<FieldLabel>Group by</FieldLabel>
							<Controller
								control={form.control}
								name="groupBy"
								render={({ field }) => (
									<div className="flex flex-col gap-2">
										{field.value.map((property, index) => (
											<div key={index} className="flex items-center gap-2">
												<PropertyInput
													projectId={projectId}
													eventName={eventName}
													metric={labelMetric}
													withBuiltIns
													aria-label={`Group by ${index + 1}`}
													value={property}
													onValueChange={(next) =>
														field.onChange(
															field.value.map((current, position) =>
																position === index ? next : current
															)
														)
													}
													invalid={!!errors.groupBy?.[index]}
													placeholder={
														isMetrics ? "Choose a label" : "Choose a property"
													}
												/>
												<Button
													type="button"
													variant="ghost"
													size="icon-sm"
													aria-label="Remove group by"
													onClick={() =>
														field.onChange(
															field.value.filter(
																(_, position) => position !== index
															)
														)
													}
												>
													<XIcon />
												</Button>
											</div>
										))}
										<Button
											type="button"
											variant="outline"
											size="sm"
											className="self-start"
											disabled={field.value.length >= maxGroups}
											onClick={() => field.onChange([...field.value, ""])}
										>
											<PlusIcon />
											Add group by
										</Button>
									</div>
								)}
							/>
							<FieldDescription>
								{isPie
									? `Each value of this ${isMetrics ? "label" : "property"} is a slice, sized over the whole time range.`
									: `Up to ${maxGroupBy} ${isMetrics ? "labels" : "properties"}.`}
							</FieldDescription>
							<FieldError
								errors={[
									errors.groupBy?.root ??
										(Array.isArray(errors.groupBy)
											? errors.groupBy.find(Boolean)
											: errors.groupBy),
								]}
							/>
						</Field>
					)}
					{isPie && (
						<Field data-invalid={!!errors.limit}>
							<FieldLabel htmlFor="panel-limit">Limit</FieldLabel>
							<Input
								id="panel-limit"
								inputMode="numeric"
								autoComplete="off"
								placeholder={`Up to ${maxRowLimit}`}
								aria-invalid={!!errors.limit}
								{...form.register("limit")}
							/>
							<FieldDescription>
								Only the largest groups are loaded. Leave empty for all.
							</FieldDescription>
							<FieldError errors={[errors.limit]} />
						</Field>
					)}
					{(readsActorId || isActors) && (
						<Field data-invalid={!!errors.actorKind}>
							<FieldLabel htmlFor="panel-actor-kind">Actor kind</FieldLabel>
							<Controller
								control={form.control}
								name="actorKind"
								render={({ field }) => (
									<ActorKindSelect
										id="panel-actor-kind"
										projectId={projectId}
										value={field.value}
										onValueChange={field.onChange}
										aria-label="Actor kind"
									/>
								)}
							/>
							<FieldError errors={[errors.actorKind]} />
						</Field>
					)}
					<Field>
						<FieldLabel>Filters</FieldLabel>
						<FilterFields
							control={form.control}
							name="filters"
							errors={errors}
							watched={values.filters as PanelFormValues["filters"]}
							projectId={projectId}
							eventName={eventName}
							actorKind={values.actorKind ?? ""}
							metric={labelMetric}
							variableNames={variableNames}
							canAdd={filterCount < maxFilters}
							ariaPrefix="Filter"
						/>
						<FieldDescription>
							{isMetrics
								? `Up to ${maxFilters} filters, on labels.`
								: `Up to ${maxFilters} filters, including the cohort's.`}
						</FieldDescription>
						<FieldError
							errors={[
								errors.filters?.root,
								errors.filters?.message
									? { message: errors.filters.message }
									: undefined,
							]}
						/>
					</Field>
					{!isMetrics && !isActors && (
						<Field data-invalid={!!errors.cohortEvent}>
							<FieldLabel htmlFor="panel-cohort-event">Cohort</FieldLabel>
							<Controller
								control={form.control}
								name="cohortEvent"
								render={({ field }) => (
									<EventNameInput
										id="panel-cohort-event"
										projectId={projectId}
										value={field.value}
										onValueChange={field.onChange}
										invalid={!!errors.cohortEvent}
										placeholder="Everyone"
									/>
								)}
							/>
							<FieldDescription>
								Only count users who did this. Leave empty to count everyone.
							</FieldDescription>
							<FieldError errors={[errors.cohortEvent]} />
							{(values.cohortEvent?.trim() ?? "") !== "" && (
								<FilterFields
									control={form.control}
									name="cohortFilters"
									errors={errors}
									watched={values.cohortFilters as PanelFormValues["filters"]}
									projectId={projectId}
									eventName={values.cohortEvent?.trim()}
									actorKind={values.actorKind ?? ""}
									variableNames={[]}
									canAdd={filterCount < maxFilters}
									ariaPrefix="Cohort filter"
								/>
							)}
						</Field>
					)}
					{isActors && (
						<ActorFields
							control={form.control}
							errors={errors}
							kind={chosenActorKind}
							family={actorFamily}
							acquisitionGroup={values.acquisitionGroup ?? "all"}
							acquisitionDimension={values.acquisitionDimension ?? ""}
						/>
					)}
					{!isTable &&
						!isPie &&
						!(isActors && isWholeRangeFamily(actorFamily)) && (
							<Field>
								<FieldLabel htmlFor="panel-interval">Interval</FieldLabel>
								<Controller
									control={form.control}
									name="interval"
									render={({ field }) => (
										<OptionSelect
											id="panel-interval"
											value={field.value}
											onValueChange={field.onChange}
											options={
												isActors
													? (Object.fromEntries(
															actorIntervals.map((interval) => [
																interval,
																intervalLabels[interval],
															])
														) as Record<string, string>)
													: intervalLabels
											}
											className="w-full"
										/>
									)}
								/>
							</Field>
						)}
					{!isTable && !isPie && !isActors && (
						<Field data-invalid={!!errors.minInterval}>
							<FieldLabel htmlFor="panel-min-interval">Min interval</FieldLabel>
							<Controller
								control={form.control}
								name="minInterval"
								render={({ field }) => (
									<OptionSelect
										id="panel-min-interval"
										value={field.value}
										onValueChange={field.onChange}
										options={minIntervalLabels}
										className="w-full"
									/>
								)}
							/>
							<FieldDescription>
								The automatic interval is never narrower than this.
							</FieldDescription>
							<FieldError errors={[errors.minInterval]} />
						</Field>
					)}
					{values.type && (
						<Field>
							<FieldLabel>Format</FieldLabel>
							<FormatFields
								control={form.control}
								prefix=""
								defaultLabel="Default (number)"
								ariaPrefix="Panel"
								error={errors.decimals}
							/>
						</Field>
					)}
					{values.type === "stat" && (
						<Field>
							<FieldLabel htmlFor="panel-reduce">Value</FieldLabel>
							<Controller
								control={form.control}
								name="reduce"
								render={({ field }) => (
									<OptionSelect
										id="panel-reduce"
										value={field.value}
										onValueChange={field.onChange}
										options={allowedReductions}
										className="w-full"
									/>
								)}
							/>
							<FieldDescription>
								How the values in the time range become the one number shown.
							</FieldDescription>
						</Field>
					)}
					{values.type === "stat" && (
						<Field>
							<FieldLabel>Colours</FieldLabel>
							<ThresholdFields
								control={form.control}
								name="thresholds"
								rowErrors={errors.thresholds}
							/>
							<FieldDescription>
								The first rule the value matches sets its colour.
							</FieldDescription>
						</Field>
					)}
					{values.type && isChart(values.type) && !values.groupBy?.length && (
						<SeriesNameField
							control={form.control}
							errors={errors}
							placeholder={isMetrics && metricName ? metricName : undefined}
						/>
					)}
					{values.type && isChart(values.type) && (
						<AxisFields control={form.control} errors={errors} />
					)}
					{values.type === "timeseries" && (
						<SmoothField control={form.control} />
					)}
					{values.type && hasLegend(values.type) && (
						<LegendField control={form.control} />
					)}
					{isPie && <PieFields control={form.control} errors={errors} />}
					{isHeatmap && <ColorScaleField control={form.control} />}
					{values.type !== "stat" && !isHeatmap && (
						<DisplayFields
							control={form.control}
							errors={errors}
							projectId={projectId}
							eventName={eventName}
							metric={labelMetric}
							property={values.groupBy?.[0] ?? ""}
						/>
					)}
				</FieldGroup>
				<div className="flex flex-col gap-2 lg:sticky lg:top-0 lg:self-start">
					<h3 className="text-[13px] font-medium">Preview</h3>
					<div className="h-72">
						<DashboardPanel
							projectId={projectId}
							scopeKey={`${dashboardId}-editor`}
							panel={previewPanel}
							timeRange={timeRange}
							variableValues={variableValues}
						/>
					</div>
					{previewStale && (
						<p className="text-xs text-muted-foreground">
							Fix the highlighted fields to update the preview.
						</p>
					)}
				</div>
			</div>
			<SheetFooter className="flex-row justify-end border-t">
				<Button type="button" variant="outline" onClick={onClose}>
					Cancel
				</Button>
				<Button type="submit">Apply</Button>
			</SheetFooter>
		</form>
	)
}
