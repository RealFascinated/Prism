import { Controller } from "react-hook-form"
import type { Control } from "react-hook-form"
import { Field, FieldLabel } from "@/components/ui/field"
import { Switch } from "@/components/ui/switch"
import type { PanelFormValues } from "@/lib/panels/panel-form"

type SmoothFieldProps = {
	control: Control<PanelFormValues>
}

export function SmoothField({ control }: SmoothFieldProps) {
	return (
		<Field orientation="horizontal">
			<Controller
				control={control}
				name="smooth"
				render={({ field }) => (
					<Switch
						id="panel-smooth"
						checked={field.value}
						onCheckedChange={field.onChange}
					/>
				)}
			/>
			<FieldLabel htmlFor="panel-smooth">Smooth lines</FieldLabel>
		</Field>
	)
}
