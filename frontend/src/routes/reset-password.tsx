import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { createFileRoute, useRouter } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import type { z } from "zod"
import { AuthCard } from "@/components/auth-card"
import { AuthLink } from "@/components/auth-link"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { api } from "@/lib/api"
import { resetPasswordSchema } from "@/lib/auth-schemas"
import { errorMessage, invalidLinkMessage, toApiError } from "@/lib/api-error"
import { pageTitle } from "@/lib/page-title"
import { tokenSearchSchema } from "@/lib/session"

type ResetValues = z.infer<typeof resetPasswordSchema>

export const Route = createFileRoute("/reset-password")({
	validateSearch: tokenSearchSchema,
	head: () => ({ meta: [{ title: pageTitle("Reset password") }] }),
	component: ResetPasswordPage,
})

function ResetPasswordPage() {
	const { token } = Route.useSearch()

	if (!token) {
		return (
			<AuthCard title="Reset password" description="This link can't be used.">
				<div className="flex flex-col gap-4 text-sm">
					<FormMessage message={invalidLinkMessage} />
					<AuthLink to="/forgot-password">Request a new link</AuthLink>
				</div>
			</AuthCard>
		)
	}

	return <ResetPasswordForm token={token} />
}

function ResetPasswordForm({ token }: { token: string }) {
	const router = useRouter()
	const queryClient = useQueryClient()
	const form = useForm<ResetValues>({
		resolver: zodResolver(resetPasswordSchema),
		defaultValues: { newPassword: "", confirmPassword: "" },
	})
	const errors = form.formState.errors

	const resetPassword = useMutation({
		mutationFn: async (values: ResetValues) => {
			const { error, response } = await api.POST(
				"/api/v1/auth/reset-password",
				{ body: { token, newPassword: values.newPassword } }
			)
			if (!response.ok) {
				throw toApiError(error, response)
			}
		},
		onSuccess: async () => {
			queryClient.clear()
			await router.navigate({
				to: "/login",
				search: { notice: "password-reset" },
			})
		},
	})

	return (
		<AuthCard title="Reset password" description="Choose a new password.">
			<form
				noValidate
				onSubmit={form.handleSubmit((values) => resetPassword.mutate(values))}
			>
				<FieldGroup>
					<Field data-invalid={!!errors.newPassword}>
						<FieldLabel htmlFor="newPassword">New password</FieldLabel>
						<Input
							id="newPassword"
							type="password"
							autoComplete="new-password"
							aria-invalid={!!errors.newPassword}
							{...form.register("newPassword")}
						/>
						<FieldError errors={[errors.newPassword]} />
					</Field>
					<Field data-invalid={!!errors.confirmPassword}>
						<FieldLabel htmlFor="confirmPassword">Confirm password</FieldLabel>
						<Input
							id="confirmPassword"
							type="password"
							autoComplete="new-password"
							aria-invalid={!!errors.confirmPassword}
							{...form.register("confirmPassword")}
						/>
						<FieldError errors={[errors.confirmPassword]} />
					</Field>
					{resetPassword.error && (
						<FormMessage message={errorMessage(resetPassword.error)} />
					)}
					<Button type="submit" disabled={resetPassword.isPending}>
						{resetPassword.isPending ? "Saving…" : "Reset password"}
					</Button>
				</FieldGroup>
			</form>
		</AuthCard>
	)
}
