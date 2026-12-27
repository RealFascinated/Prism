import { zodResolver } from "@hookform/resolvers/zod"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { FormMessage } from "@/components/shared/form-message"
import { Button } from "@/components/ui/button"
import { FieldGroup } from "@/components/ui/field"
import { TextField } from "@/components/shared/text-field"
import { errorMessage } from "@/lib/http/api-error"
import { emailSchema } from "@/lib/account/auth-schemas"

const emailFormSchema = z.object({ email: emailSchema })
type EmailValues = z.infer<typeof emailFormSchema>

export function EmailForm({
	submitLabel,
	isPending,
	error,
	onSubmit,
}: {
	submitLabel: string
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
				<TextField
					id="email"
					label="Email"
					error={errors.email}
					type="email"
					autoComplete="email"
					{...form.register("email")}
				/>
				{error ? <FormMessage message={errorMessage(error)} /> : null}
				<Button type="submit" disabled={isPending}>
					{isPending ? "Sending…" : submitLabel}
				</Button>
			</FieldGroup>
		</form>
	)
}
