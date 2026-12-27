import { Controller } from "react-hook-form"
import type { Control } from "react-hook-form"
import { OptionSelect } from "@/components/shared/option-select"
import { Field, FieldLabel } from "@/components/ui/field"
import { type PanelFormValues, legendLabels } from "@/lib/panels/panel-form"

type LegendFieldProps = {
	control: Control<PanelFormValues>
}

export function LegendField({ control }: LegendFieldProps) {
	return (
		<Field>
			<FieldLabel htmlFor="panel-legend">Legend</FieldLabel>
			<Controller
				control={control}
				name="legend"
				render={({ field }) => (
					<OptionSelect
						id="panel-legend"
						value={field.value}
						onValueChange={field.onChange}
						options={legendLabels}
						className="w-full"
					/>
				)}
			/>
		</Field>
	)
}
