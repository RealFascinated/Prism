import { PlusIcon, XIcon } from "lucide-react"
import { Hint } from "@/components/shared/hint"
import {
	type Control,
	Controller,
	type FieldErrors,
	useFieldArray,
} from "react-hook-form"
import { OptionSelect } from "@/components/shared/option-select"
import { Button } from "@/components/ui/button"
import { Field, FieldError } from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import type { PanelFormValues } from "@/lib/panels/panel-form"
import {
	maxThresholds,
	type ThresholdColor,
	thresholdColors,
	thresholdOperatorLabels,
	thresholdSwatchClasses,
} from "@/lib/panels/thresholds"
import { cn } from "cn"

type ThresholdFieldName = "thresholds" | `metrics.${number}.thresholds`

type ThresholdFieldsProps = {
	control: Control<PanelFormValues>
	name: ThresholdFieldName
	/** Names the rows for screen readers, e.g. "Colour rule" or "Column 2 colour rule". */
	ariaPrefix?: string
	rowErrors?: FieldErrors<PanelFormValues>["thresholds"]
}

/** Colour rules for a value: the first row a value matches decides its colour. */
export function ThresholdFields({
	control,
	name,
	ariaPrefix = "Colour rule",
	rowErrors,
}: ThresholdFieldsProps) {
	const rules = useFieldArray({ control, name: name as "thresholds" })
	return (
		<div className="flex flex-col gap-2">
			{rules.fields.map((item, index) => (
				<Field key={item.id} className="gap-1">
					<div className="flex items-center gap-2">
						<Controller
							control={control}
							name={`${name}.${index}.op` as "thresholds.0.op"}
							render={({ field }) => (
								<OptionSelect
									aria-label={`${ariaPrefix} ${index + 1} operator`}
									value={field.value}
									onValueChange={field.onChange}
									options={thresholdOperatorLabels}
									className="w-20 shrink-0"
								/>
							)}
						/>
						<Controller
							control={control}
							name={`${name}.${index}.value` as "thresholds.0.value"}
							render={({ field }) => (
								<Input
									inputMode="decimal"
									autoComplete="off"
									placeholder="Value"
									aria-label={`${ariaPrefix} ${index + 1} value`}
									aria-invalid={!!rowErrors?.[index]?.value}
									value={field.value}
									onChange={field.onChange}
								/>
							)}
						/>
						<Controller
							control={control}
							name={`${name}.${index}.color` as "thresholds.0.color"}
							render={({ field }) => (
								<ColorPicker
									label={`${ariaPrefix} ${index + 1} colour`}
									value={field.value}
									onChange={field.onChange}
								/>
							)}
						/>
						<Button
							type="button"
							variant="ghost"
							size="icon-sm"
							aria-label={`Remove ${ariaPrefix.toLowerCase()} ${index + 1}`}
							onClick={() => rules.remove(index)}
						>
							<XIcon />
						</Button>
					</div>
					<FieldError errors={[rowErrors?.[index]?.value]} />
				</Field>
			))}
			<Button
				type="button"
				variant="outline"
				size="sm"
				className="self-start"
				disabled={rules.fields.length >= maxThresholds}
				onClick={() => rules.append({ op: "gte", value: "", color: "green" })}
			>
				<PlusIcon />
				Add rule
			</Button>
		</div>
	)
}

type ColorPickerProps = {
	label: string
	value: ThresholdColor
	onChange: (color: ThresholdColor) => void
}

function ColorPicker({ label, value, onChange }: ColorPickerProps) {
	return (
		<div role="radiogroup" aria-label={label} className="flex shrink-0 gap-1">
			{thresholdColors.map((color) => (
				<Hint key={color} content={color}>
					<button
						type="button"
						role="radio"
						aria-checked={color === value}
						aria-label={color}
						className={cn(
							"size-5 rounded-full outline-offset-2",
							thresholdSwatchClasses[color],
							color === value && "outline-2 outline-foreground"
						)}
						onClick={() => onChange(color)}
					/>
				</Hint>
			))}
		</div>
	)
}
