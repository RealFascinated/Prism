import { zodResolver } from "@hookform/resolvers/zod"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { errorMessage } from "@/lib/api-error"

const emailSchema = z.object({
	email: z
		.string()
		.max(254, "Email is too long.")
		.pipe(z.email("Enter a valid email.")),
})
type EmailValues = z.infer<typeof emailSchema>

export function EmailForm({
	submitLabel,
	pendingLabel,
	isPending,
	error,
	onSubmit,
}: {
	submitLabel: string
	pendingLabel: string
	isPending: boolean
	error: unknown
	onSubmit: (email: string) => void
}) {
	const form = useForm<EmailValues>({
		resolver: zodResolver(emailSchema),
		defaultValues: { email: "" },
	})
	const errors = form.formState.errors

	return (
		<form
			noValidate
			onSubmit={form.handleSubmit((values) => onSubmit(values.email))}
		>
			<FieldGroup>
				<Field data-invalid={!!errors.email}>
					<FieldLabel htmlFor="email">Email</FieldLabel>
					<Input
						id="email"
						type="email"
						autoComplete="email"
						aria-invalid={!!errors.email}
						{...form.register("email")}
					/>
					<FieldError errors={[errors.email]} />
				</Field>
				{error ? (
					<p role="alert" className="text-sm text-destructive">
						{errorMessage(error)}
					</p>
				) : null}
				<Button type="submit" disabled={isPending}>
					{isPending ? pendingLabel : submitLabel}
				</Button>
			</FieldGroup>
		</form>
	)
}
