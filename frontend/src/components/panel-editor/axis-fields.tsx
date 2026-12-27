import { type Control, Controller, type FieldErrors } from "react-hook-form"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import type { PanelFormValues } from "@/lib/panels/panel-form"

type AxisFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
}

const axisBounds = [
	{ name: "yMin", label: "Minimum", hint: "Min" },
	{ name: "yMax", label: "Maximum", hint: "Max" },
] as const

export function AxisFields({ control, errors }: AxisFieldsProps) {
	return (
		<Field>
			<FieldLabel>Axis</FieldLabel>
			<div className="flex items-start gap-2">
				{axisBounds.map((bound) => (
					<Field key={bound.name} data-invalid={!!errors[bound.name]}>
						<Controller
							control={control}
							name={bound.name}
							render={({ field }) => (
								<Input
									autoComplete="off"
									inputMode="decimal"
									aria-label={bound.label}
									placeholder="Auto"
									aria-invalid={!!errors[bound.name]}
									value={field.value}
									onChange={field.onChange}
								/>
							)}
						/>
						<FieldDescription>{bound.hint}</FieldDescription>
						<FieldError errors={[errors[bound.name]]} />
					</Field>
				))}
			</div>
			<FieldDescription>Leave empty to fit the data.</FieldDescription>
		</Field>
	)
}
