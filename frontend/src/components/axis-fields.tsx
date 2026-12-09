import { type Control, Controller, type FieldErrors } from "react-hook-form"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import type { PanelFormValues } from "@/lib/panel-form"

type AxisFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
}

export function AxisFields({ control, errors }: AxisFieldsProps) {
	return (
		<Field>
			<FieldLabel>Axis</FieldLabel>
			<div className="flex items-start gap-2">
				<Field data-invalid={!!errors.yMin}>
					<Controller
						control={control}
						name="yMin"
						render={({ field }) => (
							<Input
								autoComplete="off"
								inputMode="decimal"
								aria-label="Minimum"
								placeholder="Auto"
								aria-invalid={!!errors.yMin}
								value={field.value}
								onChange={field.onChange}
							/>
						)}
					/>
					<FieldDescription>Min</FieldDescription>
					<FieldError errors={[errors.yMin]} />
				</Field>
				<Field data-invalid={!!errors.yMax}>
					<Controller
						control={control}
						name="yMax"
						render={({ field }) => (
							<Input
								autoComplete="off"
								inputMode="decimal"
								aria-label="Maximum"
								placeholder="Auto"
								aria-invalid={!!errors.yMax}
								value={field.value}
								onChange={field.onChange}
							/>
						)}
					/>
					<FieldDescription>Max</FieldDescription>
					<FieldError errors={[errors.yMax]} />
				</Field>
			</div>
			<FieldDescription>Leave empty to fit the data.</FieldDescription>
		</Field>
	)
}
