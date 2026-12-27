import type { Control, FieldErrors } from "react-hook-form"
import { defaultSeriesName } from "@/lib/panels/display"
import type { PanelFormValues } from "@/lib/panels/panel-form"
import { InputField } from "@/components/panel-editor/controlled-fields"

type SeriesNameFieldProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
	/** Shown as the name when empty; the metric name for metric panels. */
	placeholder?: string
}

export function SeriesNameField({
	control,
	errors,
	placeholder = defaultSeriesName,
}: SeriesNameFieldProps) {
	return (
		<InputField
			control={control}
			name="seriesName"
			id="panel-series-name"
			label="Display name"
			description="Name shown in the legend and tooltip."
			error={errors.seriesName}
			placeholder={placeholder}
		/>
	)
}
