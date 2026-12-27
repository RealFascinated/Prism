import { ArrowDownIcon, ArrowUpIcon, PlusIcon, XIcon } from "lucide-react"
import { Controller, useFieldArray } from "react-hook-form"
import type {
	FieldErrors,
	UseFormSetValue,
	Control,
	DeepPartial,
} from "react-hook-form"
import { FormatFields } from "@/components/panel-editor/format-fields"
import { OptionSelect } from "@/components/shared/option-select"
import { ThresholdFields } from "@/components/panel-editor/threshold-fields"
import { PropertyInput } from "@/components/panel-editor/registry-inputs"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { acceptsProperty, requiresProperty } from "@/lib/panels/aggregations"
import {
	formatAfterActorMeasureChange,
	isActorMeasure,
} from "@/lib/panels/actor-measures"
import {
	defaultFormatChoice,
	type Measure,
	maxMetrics,
	maxRowLimit,
	metricKeyFor,
	newMetric,
	ratePerLabels,
	orderDirectionLabels,
	type PanelFormValues,
} from "@/lib/panels/panel-form"

type TableFieldsProps = {
	control: Control<PanelFormValues>
	setValue: UseFormSetValue<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
	values: DeepPartial<PanelFormValues>
	projectId: string
	eventName: string | undefined
	/** The aggregations a column can use, by label. */
	aggregationOptions: Record<string, string>
	/** The aggregation a new column starts with. */
	newColumnAggregation: Measure
	/** Whether a column can read an event property; metric columns cannot. */
	columnsReadProperty: boolean
	/** What the entries are called: the table's columns or a time series' series. */
	noun?: "Column" | "Series"
	/** Whether to offer row order, row limit and per-column format and colours (tables only). */
	tableOptions?: boolean
}

/** Columns, row order and row limit of a table panel; for a time series, its named series. */
export function TableFields({
	control,
	setValue,
	errors,
	values,
	projectId,
	eventName,
	aggregationOptions,
	newColumnAggregation,
	columnsReadProperty,
	noun = "Column",
	tableOptions = true,
}: TableFieldsProps) {
	const lowerNoun = noun.toLowerCase()
	const columns = useFieldArray({ control, name: "metrics" })
	const groupBy = (values.groupBy ?? []).flatMap((property) =>
		property ? [property] : []
	)
	const metrics = values.metrics ?? []
	const keys = metrics.map((metric) => metric?.key ?? "")
	const orderOptions: Record<string, string> = {
		"": "First column",
		...Object.fromEntries(
			groupBy.map((property) => [
				property,
				values.groupLabels?.[property] || property,
			])
		),
		...Object.fromEntries(
			metrics.map((metric) => [
				metric?.key ?? "",
				metric?.label || metric?.key || "",
			])
		),
	}

	const rename = (index: number, label: string) => {
		const current = metrics.at(index)
		const others = [
			...keys.filter((_, position) => position !== index),
			...groupBy,
		]
		setValue(`metrics.${index}.label`, label, { shouldDirty: true })
		const derivedFromOldLabel =
			current && current.key === metricKeyFor(current.label ?? "", others)
		if (derivedFromOldLabel && label.trim() !== "") {
			const key = metricKeyFor(label, others)
			setValue(`metrics.${index}.key`, key, { shouldDirty: true })
			if (values.orderBy === current.key) {
				setValue("orderBy", key, { shouldDirty: true })
			}
		}
	}

	return (
		<>
			<Field data-invalid={!!errors.metrics}>
				<FieldLabel>{noun === "Column" ? "Columns" : noun}</FieldLabel>
				<div className="flex flex-col gap-3">
					{columns.fields.map((item, index) => {
						const rowErrors = errors.metrics?.[index]
						const aggregation = metrics[index]?.aggregation ?? "count"
						return (
							<div
								key={item.id}
								className="flex flex-col gap-2 rounded-md border p-2"
							>
								<div className="flex items-start gap-2">
									<Field data-invalid={!!rowErrors?.label}>
										<Input
											aria-label={`${noun} ${index + 1} name`}
											autoComplete="off"
											placeholder={`${noun} name`}
											aria-invalid={!!rowErrors?.label}
											value={metrics[index]?.label ?? ""}
											onChange={(event) => rename(index, event.target.value)}
										/>
										<FieldError errors={[rowErrors?.label]} />
									</Field>
									<Button
										type="button"
										variant="ghost"
										size="icon-sm"
										aria-label={`Move ${lowerNoun} up`}
										disabled={index === 0}
										onClick={() => columns.swap(index, index - 1)}
									>
										<ArrowUpIcon />
									</Button>
									<Button
										type="button"
										variant="ghost"
										size="icon-sm"
										aria-label={`Move ${lowerNoun} down`}
										disabled={index === columns.fields.length - 1}
										onClick={() => columns.swap(index, index + 1)}
									>
										<ArrowDownIcon />
									</Button>
									<Button
										type="button"
										variant="ghost"
										size="icon-sm"
										aria-label={`Remove ${lowerNoun}`}
										onClick={() => columns.remove(index)}
									>
										<XIcon />
									</Button>
								</div>
								<div className="grid grid-cols-2 gap-2">
									<Controller
										control={control}
										name={`metrics.${index}.aggregation`}
										render={({ field }) => (
											<OptionSelect
												aria-label={`${noun} ${index + 1} aggregation`}
												value={field.value}
												onValueChange={(next) => {
													if (tableOptions && isActorMeasure(next)) {
														setValue(
															`metrics.${index}.format`,
															formatAfterActorMeasureChange(
																metrics[index]?.format ?? defaultFormatChoice,
																aggregation,
																next,
																defaultFormatChoice
															)
														)
													}
													field.onChange(next)
												}}
												options={aggregationOptions}
												className="w-full"
											/>
										)}
									/>
									{aggregation === "rate" && (
										<Controller
											control={control}
											name={`metrics.${index}.per`}
											render={({ field }) => (
												<OptionSelect
													aria-label={`${noun} ${index + 1} rate unit`}
													value={field.value}
													onValueChange={field.onChange}
													options={ratePerLabels}
													className="w-full"
												/>
											)}
										/>
									)}
									{columnsReadProperty && acceptsProperty(aggregation) && (
										<Field data-invalid={!!rowErrors?.property}>
											<Controller
												control={control}
												name={`metrics.${index}.property`}
												render={({ field }) => (
													<PropertyInput
														projectId={projectId}
														eventName={eventName}
														aria-label={`${noun} ${index + 1} property`}
														value={field.value}
														onValueChange={field.onChange}
														invalid={!!rowErrors?.property}
														placeholder={
															requiresProperty(aggregation)
																? "Choose a property"
																: "Event value"
														}
													/>
												)}
											/>
											<FieldError errors={[rowErrors?.property]} />
										</Field>
									)}
								</div>
								{tableOptions && (
									<>
										<FormatFields
											control={control}
											prefix={`metrics.${index}.`}
											defaultLabel="Default (panel format)"
											ariaPrefix={`Column ${index + 1}`}
											error={rowErrors?.decimals}
										/>
										<div className="flex flex-col gap-2">
											<span className="text-xs text-muted-foreground">
												Colours
											</span>
											<ThresholdFields
												control={control}
												name={`metrics.${index}.thresholds`}
												ariaPrefix={`Column ${index + 1} colour rule`}
												rowErrors={rowErrors?.thresholds}
											/>
										</div>
									</>
								)}
							</div>
						)
					})}
					<Button
						type="button"
						variant="outline"
						size="sm"
						className="self-start"
						disabled={columns.fields.length >= maxMetrics}
						onClick={() =>
							columns.append(
								newMetric(newColumnAggregation, [...keys, ...groupBy])
							)
						}
					>
						<PlusIcon />
						Add {lowerNoun}
					</Button>
				</div>
				<FieldDescription>
					Up to {maxMetrics} {lowerNoun === "column" ? "columns" : lowerNoun}.
				</FieldDescription>
				<FieldError
					errors={[
						errors.metrics?.root,
						errors.metrics?.message
							? { message: errors.metrics.message }
							: undefined,
					]}
				/>
			</Field>
			{tableOptions && (
				<div className="grid grid-cols-3 gap-2">
					<Field className="col-span-2" data-invalid={!!errors.orderBy}>
						<FieldLabel htmlFor="panel-order-by">Sort by</FieldLabel>
						<div className="grid grid-cols-2 gap-2">
							<Controller
								control={control}
								name="orderBy"
								render={({ field }) => (
									<OptionSelect
										id="panel-order-by"
										value={field.value}
										onValueChange={field.onChange}
										options={orderOptions}
										className="w-full"
									/>
								)}
							/>
							<Controller
								control={control}
								name="orderDirection"
								render={({ field }) => (
									<OptionSelect
										aria-label="Sort direction"
										value={field.value}
										onValueChange={field.onChange}
										options={orderDirectionLabels}
										className="w-full"
									/>
								)}
							/>
						</div>
						<FieldError errors={[errors.orderBy]} />
					</Field>
					<Field data-invalid={!!errors.limit}>
						<FieldLabel htmlFor="panel-limit">Rows</FieldLabel>
						<Input
							id="panel-limit"
							inputMode="numeric"
							autoComplete="off"
							placeholder={`Up to ${maxRowLimit}`}
							aria-invalid={!!errors.limit}
							{...control.register("limit")}
						/>
						<FieldError errors={[errors.limit]} />
					</Field>
				</div>
			)}
		</>
	)
}
