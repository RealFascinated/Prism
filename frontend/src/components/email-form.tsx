import { zodResolver } from "@hookform/resolvers/zod"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { errorMessage } from "@/lib/api-error"
import { emailSchema } from "@/lib/auth-schemas"

const emailFormSchema = z.object({ email: emailSchema })
type EmailValues = z.infer<typeof emailFormSchema>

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
		resolver: zodResolver(emailFormSchema),
		defaultValues: { email: "" },
	})
	const errors = form.formState.errors

	return (
		<form
			method="post"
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
				{error ? <FormMessage message={errorMessage(error)} /> : null}
				<Button type="submit" disabled={isPending}>
					{isPending ? pendingLabel : submitLabel}
				</Button>
			</FieldGroup>
		</form>
	)
}
