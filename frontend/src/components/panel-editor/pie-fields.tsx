import type { Control, FieldErrors } from "react-hook-form"
import { defaultMaxSlices } from "@/lib/dashboard/dashboards"
import { type PanelFormValues, sliceLabelLabels } from "@/lib/panels/panel-form"
import {
	InputField,
	SelectField,
	SwitchField,
} from "@/components/panel-editor/controlled-fields"

type PieFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
}

/** Pie options: ring or full circle, slice labels and how many slices show before "Other". */
export function PieFields({ control, errors }: PieFieldsProps) {
	return (
		<>
			<SwitchField
				control={control}
				name="donut"
				id="panel-donut"
				label="Donut"
			/>
			<SelectField
				control={control}
				name="showValues"
				id="panel-show-values"
				label="Slice labels"
				options={sliceLabelLabels}
			/>
			<InputField
				control={control}
				name="maxSlices"
				id="panel-max-slices"
				label="Most slices"
				description='The rest are added up into one "Other" slice.'
				error={errors.maxSlices}
				inputMode="numeric"
				placeholder={String(defaultMaxSlices)}
			/>
		</>
	)
}
