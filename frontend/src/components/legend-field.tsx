import { Controller } from "react-hook-form"
import type { Control } from "react-hook-form"
import { OptionSelect } from "@/components/option-select"
import { Field, FieldLabel } from "@/components/ui/field"
import { type PanelFormValues, legendLabels } from "@/lib/panel-form"

type LegendFieldProps = {
	control: Control<PanelFormValues>
}

/** Legend position select for the panel types that have a legend. */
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
