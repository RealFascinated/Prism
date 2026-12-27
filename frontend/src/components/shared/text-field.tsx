import type { ComponentProps, ReactNode } from "react"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"

export function TextField({
	id,
	label,
	error,
	description,
	...inputProps
}: ComponentProps<typeof Input> & {
	id: string
	label: ReactNode
	error: { message?: string } | undefined
	description?: ReactNode
}) {
	return (
		<Field data-invalid={!!error}>
			<FieldLabel htmlFor={id}>{label}</FieldLabel>
			<Input id={id} aria-invalid={!!error} {...inputProps} />
			{description && <FieldDescription>{description}</FieldDescription>}
			<FieldError errors={[error]} />
		</Field>
	)
}
