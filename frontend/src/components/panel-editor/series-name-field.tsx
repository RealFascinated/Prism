import { type Control, Controller, type FieldErrors } from "react-hook-form"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { defaultSeriesName } from "@/lib/panels/display"
import type { PanelFormValues } from "@/lib/panels/panel-form"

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
		<Field data-invalid={!!errors.seriesName}>
			<FieldLabel htmlFor="panel-series-name">Display name</FieldLabel>
			<Controller
				control={control}
				name="seriesName"
				render={({ field }) => (
					<Input
						id="panel-series-name"
						autoComplete="off"
						placeholder={placeholder}
						aria-invalid={!!errors.seriesName}
						value={field.value}
						onChange={field.onChange}
					/>
				)}
			/>
			<FieldDescription>Name shown in the legend and tooltip.</FieldDescription>
			<FieldError errors={[errors.seriesName]} />
		</Field>
	)
}
