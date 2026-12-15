import { Controller } from "react-hook-form"
import type { Control, FieldErrors } from "react-hook-form"
import { OptionSelect } from "@/components/option-select"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import {
	colorScaleLabels,
	maxValueBuckets,
	type PanelFormValues,
} from "@/lib/panel-form"

type HeatmapFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
}

/** Heatmap options: how many value ranges the metric is split into. */
export function HeatmapFields({ control, errors }: HeatmapFieldsProps) {
	return (
		<Field data-invalid={!!errors.valueBuckets}>
			<FieldLabel htmlFor="panel-value-buckets">Value ranges</FieldLabel>
			<Controller
				control={control}
				name="valueBuckets"
				render={({ field }) => (
					<Input
						id="panel-value-buckets"
						inputMode="numeric"
						autoComplete="off"
						placeholder={`Up to ${maxValueBuckets}`}
						aria-invalid={!!errors.valueBuckets}
						value={field.value}
						onChange={field.onChange}
					/>
				)}
			/>
			<FieldDescription>
				How many rows the range of values is split into.
			</FieldDescription>
			<FieldError errors={[errors.valueBuckets]} />
		</Field>
	)
}

/** The colour of the busiest cells. */
export function ColorScaleField({
	control,
}: Pick<HeatmapFieldsProps, "control">) {
	return (
		<Field>
			<FieldLabel htmlFor="panel-color-scale">Colour</FieldLabel>
			<Controller
				control={control}
				name="colorScale"
				render={({ field }) => (
					<OptionSelect
						id="panel-color-scale"
						value={field.value}
						onValueChange={field.onChange}
						options={colorScaleLabels}
						className="w-full"
					/>
				)}
			/>
		</Field>
	)
}
