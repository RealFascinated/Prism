import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { createFileRoute, useRouter } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import type { z } from "zod"
import { AuthCard } from "@/components/auth/auth-card"
import { AuthLink } from "@/components/auth/auth-link"
import { FormMessage } from "@/components/shared/form-message"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { api } from "@/lib/http/api"
import { resetPasswordSchema } from "@/lib/account/auth-schemas"
import {
	ApiError,
	errorMessage,
	invalidLinkMessage,
} from "@/lib/http/api-error"
import { requireOk } from "@/lib/http/api-request"
import { pageTitle } from "@/lib/page-title"
import { tokenSearchSchema } from "@/lib/account/session"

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
			<AuthCard title="Reset password" description={invalidLinkMessage}>
				<AuthLink to="/forgot-password">Request a new link</AuthLink>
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
			requireOk(
				await api.POST("/api/v1/auth/reset-password", {
					body: { token, newPassword: values.newPassword },
				})
			)
		},
		onSuccess: async () => {
			queryClient.clear()
			await router.navigate({
				to: "/login",
				search: { notice: "password-reset" },
			})
		},
	})

	if (
		resetPassword.error instanceof ApiError &&
		(resetPassword.error.code === "invalid_token" ||
			resetPassword.error.code === "token_expired")
	) {
		return (
			<AuthCard
				title="Reset password"
				description={errorMessage(resetPassword.error)}
			>
				<AuthLink to="/forgot-password">Request a new link</AuthLink>
			</AuthCard>
		)
	}

	return (
		<AuthCard title="Reset password" description="Choose a new password.">
			<form
				method="post"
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
