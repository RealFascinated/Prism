import type { Control, FieldErrors } from "react-hook-form"
import {
	colorScaleLabels,
	maxValueBuckets,
	type PanelFormValues,
} from "@/lib/panels/panel-form"
import {
	InputField,
	SelectField,
} from "@/components/panel-editor/controlled-fields"

type HeatmapFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
}

export function HeatmapFields({ control, errors }: HeatmapFieldsProps) {
	return (
		<InputField
			control={control}
			name="valueBuckets"
			id="panel-value-buckets"
			label="Value ranges"
			description="How many rows the range of values is split into."
			error={errors.valueBuckets}
			inputMode="numeric"
			placeholder={`Up to ${maxValueBuckets}`}
		/>
	)
}

/** The colour of the busiest cells. */
export function ColorScaleField({
	control,
}: Pick<HeatmapFieldsProps, "control">) {
	return (
		<SelectField
			control={control}
			name="colorScale"
			id="panel-color-scale"
			label="Colour"
			options={colorScaleLabels}
		/>
	)
}
