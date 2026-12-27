import { Controller } from "react-hook-form"
import type { Control, FieldErrors } from "react-hook-form"
import { OptionSelect } from "@/components/shared/option-select"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Switch } from "@/components/ui/switch"
import { defaultMaxSlices } from "@/lib/dashboard/dashboards"
import { type PanelFormValues, sliceLabelLabels } from "@/lib/panels/panel-form"

type PieFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
}

/** Pie options: ring or full circle, slice labels and how many slices show before "Other". */
export function PieFields({ control, errors }: PieFieldsProps) {
	return (
		<>
			<Field orientation="horizontal">
				<Controller
					control={control}
					name="donut"
					render={({ field }) => (
						<Switch
							id="panel-donut"
							checked={field.value}
							onCheckedChange={field.onChange}
						/>
					)}
				/>
				<FieldLabel htmlFor="panel-donut">Donut</FieldLabel>
			</Field>
			<Field>
				<FieldLabel htmlFor="panel-show-values">Slice labels</FieldLabel>
				<Controller
					control={control}
					name="showValues"
					render={({ field }) => (
						<OptionSelect
							id="panel-show-values"
							value={field.value}
							onValueChange={field.onChange}
							options={sliceLabelLabels}
							className="w-full"
						/>
					)}
				/>
			</Field>
			<Field data-invalid={!!errors.maxSlices}>
				<FieldLabel htmlFor="panel-max-slices">Most slices</FieldLabel>
				<Controller
					control={control}
					name="maxSlices"
					render={({ field }) => (
						<Input
							id="panel-max-slices"
							inputMode="numeric"
							autoComplete="off"
							placeholder={String(defaultMaxSlices)}
							aria-invalid={!!errors.maxSlices}
							value={field.value}
							onChange={field.onChange}
						/>
					)}
				/>
				<FieldDescription>
					The rest are added up into one "Other" slice.
				</FieldDescription>
				<FieldError errors={[errors.maxSlices]} />
			</Field>
		</>
	)
}
