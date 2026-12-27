import { PlusIcon, XIcon } from "lucide-react"
import { Controller, useFieldArray } from "react-hook-form"
import type { FieldErrors, Control } from "react-hook-form"
import { ValueInput } from "@/components/panel-editor/registry-inputs"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { OptionSelect } from "@/components/shared/option-select"
import {
	maxValueLabels,
	type PanelFormValues,
	valueFormatLabels,
} from "@/lib/panels/panel-form"

type DisplayFieldsProps = {
	control: Control<PanelFormValues>
	errors: FieldErrors<PanelFormValues>
	projectId: string
	eventName: string | undefined
	/** Set for a metrics panel: the values come from this metric's label. */
	metric?: string
	/** The property whose values are renamed: the first group-by. */
	property: string
}

/** How group values are shown: a text style for all of them and a new text for chosen ones. */
export function DisplayFields({
	control,
	errors,
	projectId,
	eventName,
	metric,
	property,
}: DisplayFieldsProps) {
	const labels = useFieldArray({ control, name: "valueLabels" })
	return (
		<>
			<Field>
				<FieldLabel htmlFor="panel-value-format">Group values</FieldLabel>
				<Controller
					control={control}
					name="valueFormat"
					render={({ field }) => (
						<OptionSelect
							id="panel-value-format"
							value={field.value}
							onValueChange={field.onChange}
							options={valueFormatLabels}
							className="w-full"
						/>
					)}
				/>
				<FieldDescription>
					Readable text turns daily_claim into Daily claim.
				</FieldDescription>
			</Field>
			<Field>
				<FieldLabel>Renamed values</FieldLabel>
				<div className="flex flex-col gap-2">
					{labels.fields.map((item, index) => {
						const rowErrors = errors.valueLabels?.[index]
						return (
							<div key={item.id} className="flex items-start gap-2">
								<Field data-invalid={!!rowErrors?.raw}>
									<Controller
										control={control}
										name={`valueLabels.${index}.raw`}
										render={({ field }) => (
											<ValueInput
												projectId={projectId}
												eventName={eventName}
												metric={metric}
												property={property}
												variableNames={[]}
												aria-label={`Renamed value ${index + 1}`}
												value={field.value}
												onValueChange={field.onChange}
												invalid={!!rowErrors?.raw}
												placeholder="Value"
											/>
										)}
									/>
									<FieldError errors={[rowErrors?.raw]} />
								</Field>
								<Field data-invalid={!!rowErrors?.label}>
									<Controller
										control={control}
										name={`valueLabels.${index}.label`}
										render={({ field }) => (
											<Input
												autoComplete="off"
												aria-label={`Shown as ${index + 1}`}
												placeholder="Shown as"
												aria-invalid={!!rowErrors?.label}
												value={field.value}
												onChange={field.onChange}
											/>
										)}
									/>
									<FieldError errors={[rowErrors?.label]} />
								</Field>
								<Button
									type="button"
									variant="ghost"
									size="icon-sm"
									aria-label="Remove renamed value"
									onClick={() => labels.remove(index)}
								>
									<XIcon />
								</Button>
							</div>
						)
					})}
					<Button
						type="button"
						variant="outline"
						size="sm"
						className="self-start"
						disabled={labels.fields.length >= maxValueLabels}
						onClick={() => labels.append({ raw: "", label: "" })}
					>
						<PlusIcon />
						Rename a value
					</Button>
				</div>
				<FieldDescription>
					Shown in tables and in chart legends and tooltips.
				</FieldDescription>
			</Field>
		</>
	)
}
