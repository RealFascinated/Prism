import type { ComponentProps, ReactNode } from "react"
import { Controller } from "react-hook-form"
import type { Control, FieldPathByValue } from "react-hook-form"
import { OptionSelect } from "@/components/shared/option-select"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Switch } from "@/components/ui/switch"
import type { PanelFormValues } from "@/lib/panels/panel-form"

type ControlledFieldProps<TValue> = {
	control: Control<PanelFormValues>
	name: FieldPathByValue<PanelFormValues, TValue>
	id: string
	label: ReactNode
}

export function SwitchField({
	control,
	name,
	id,
	label,
}: ControlledFieldProps<boolean>) {
	return (
		<Field orientation="horizontal">
			<Controller
				control={control}
				name={name}
				render={({ field }) => (
					<Switch
						id={id}
						checked={field.value}
						onCheckedChange={field.onChange}
					/>
				)}
			/>
			<FieldLabel htmlFor={id}>{label}</FieldLabel>
		</Field>
	)
}

/**
 * @param props.emptyKey the option key standing for an empty form value, which a select cannot key on
 */
export function SelectField({
	control,
	name,
	id,
	label,
	options,
	emptyKey,
	invalid,
	description,
	error,
}: ControlledFieldProps<string> & {
	options: Record<string, string>
	emptyKey?: string
	invalid?: boolean
	description?: ReactNode
	error?: { message?: string }
}) {
	return (
		<Field data-invalid={invalid}>
			<FieldLabel htmlFor={id}>{label}</FieldLabel>
			<Controller
				control={control}
				name={name}
				render={({ field }) => (
					<OptionSelect
						id={id}
						value={field.value === "" ? (emptyKey ?? "") : field.value}
						onValueChange={(next) =>
							field.onChange(next === emptyKey ? "" : next)
						}
						options={options}
						className="w-full"
					/>
				)}
			/>
			{description && <FieldDescription>{description}</FieldDescription>}
			<FieldError errors={[error]} />
		</Field>
	)
}

export function InputField({
	control,
	name,
	id,
	label,
	description,
	error,
	...inputProps
}: ControlledFieldProps<string> &
	Pick<ComponentProps<"input">, "inputMode" | "placeholder"> & {
		description?: ReactNode
		error: { message?: string } | undefined
	}) {
	return (
		<Field data-invalid={!!error}>
			<FieldLabel htmlFor={id}>{label}</FieldLabel>
			<Controller
				control={control}
				name={name}
				render={({ field }) => (
					<Input
						id={id}
						autoComplete="off"
						aria-invalid={!!error}
						value={field.value}
						onChange={field.onChange}
						{...inputProps}
					/>
				)}
			/>
			{description && <FieldDescription>{description}</FieldDescription>}
			<FieldError errors={[error]} />
		</Field>
	)
}
