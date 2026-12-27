import { PlusIcon, XIcon } from "lucide-react"
import {
	type Control,
	Controller,
	type FieldErrors,
	useFieldArray,
} from "react-hook-form"
import { OptionSelect } from "@/components/shared/option-select"
import {
	PropertyInput,
	ValueInput,
} from "@/components/panel-editor/registry-inputs"
import { Button } from "@/components/ui/button"
import { Field, FieldError } from "@/components/ui/field"
import { operatorLabels, type PanelFormValues } from "@/lib/panels/panel-form"

type FilterFieldsProps = {
	control: Control<PanelFormValues>
	name: "filters" | "cohortFilters"
	errors: FieldErrors<PanelFormValues>
	watched: PanelFormValues["filters"] | undefined
	projectId: string
	eventName: string | undefined
	/** The kind `actor_id` values belong to; the value suggestions need it. */
	actorKind: string
	/** Set for a metrics panel: properties and values are label keys and values of this metric. */
	metric?: string
	variableNames: string[]
	canAdd: boolean
	ariaPrefix: string
}

/** Rows of property, operator and value filters; the main filters and the cohort's share it. */
export function FilterFields({
	control,
	name,
	errors,
	watched,
	projectId,
	eventName,
	actorKind,
	metric,
	variableNames,
	canAdd,
	ariaPrefix,
}: FilterFieldsProps) {
	const filters = useFieldArray({ control, name })
	return (
		<div className="flex flex-col gap-3">
			{filters.fields.map((item, index) => {
				const rowErrors = errors[name]?.[index]
				const property = watched?.[index]?.property ?? ""
				return (
					<div
						key={item.id}
						className="flex flex-col gap-2 rounded-md border p-2"
					>
						<div className="grid grid-cols-2 gap-2">
							<Field data-invalid={!!rowErrors?.property}>
								<Controller
									control={control}
									name={`${name}.${index}.property`}
									render={({ field }) => (
										<PropertyInput
											projectId={projectId}
											eventName={eventName}
											metric={metric}
											withBuiltIns
											aria-label={`${ariaPrefix} ${index + 1} property`}
											value={field.value}
											onValueChange={field.onChange}
											invalid={!!rowErrors?.property}
											placeholder={metric === undefined ? "Property" : "Label"}
										/>
									)}
								/>
								<FieldError errors={[rowErrors?.property]} />
							</Field>
							<Controller
								control={control}
								name={`${name}.${index}.op`}
								render={({ field }) => (
									<OptionSelect
										aria-label={`${ariaPrefix} ${index + 1} operator`}
										value={field.value}
										onValueChange={field.onChange}
										options={operatorLabels}
										className="w-full"
									/>
								)}
							/>
						</div>
						<div className="flex items-start gap-2">
							<Field data-invalid={!!rowErrors?.value}>
								<Controller
									control={control}
									name={`${name}.${index}.value`}
									render={({ field }) => (
										<ValueInput
											projectId={projectId}
											eventName={eventName}
											actorKind={actorKind}
											metric={metric}
											property={property}
											variableNames={variableNames}
											aria-label={`${ariaPrefix} ${index + 1} value`}
											value={field.value}
											onValueChange={field.onChange}
											invalid={!!rowErrors?.value}
											placeholder={
												watched?.[index]?.op === "in"
													? "Values separated by commas"
													: "Value"
											}
										/>
									)}
								/>
								<FieldError errors={[rowErrors?.value]} />
							</Field>
							<Button
								type="button"
								variant="ghost"
								size="icon-sm"
								aria-label={`Remove ${ariaPrefix.toLowerCase()}`}
								onClick={() => filters.remove(index)}
							>
								<XIcon />
							</Button>
						</div>
					</div>
				)
			})}
			<Button
				type="button"
				variant="outline"
				size="sm"
				className="self-start"
				disabled={!canAdd}
				onClick={() => filters.append({ property: "", op: "eq", value: "" })}
			>
				<PlusIcon />
				Add {ariaPrefix.toLowerCase()}
			</Button>
		</div>
	)
}
