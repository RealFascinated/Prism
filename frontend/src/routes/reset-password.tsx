import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { Link, createFileRoute, useRouter } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { AuthCard } from "@/components/auth-card"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { api } from "@/lib/api"
import { ApiError, errorMessage, toApiError } from "@/lib/api-error"
import { tokenSearchSchema } from "@/lib/session"

const resetSchema = z
	.object({
		newPassword: z
			.string()
			.min(10, "Password must be at least 10 characters.")
			.max(128, "Password must be 128 characters or fewer."),
		confirmPassword: z.string(),
	})
	.refine((values) => values.newPassword === values.confirmPassword, {
		path: ["confirmPassword"],
		message: "Passwords do not match.",
	})
type ResetValues = z.infer<typeof resetSchema>

export const Route = createFileRoute("/reset-password")({
	validateSearch: tokenSearchSchema,
	head: () => ({ meta: [{ title: "Reset password · Prism" }] }),
	component: ResetPasswordPage,
})

function ResetPasswordPage() {
	const { token } = Route.useSearch()

	if (!token) {
		return (
			<AuthCard title="Reset password" description="This link can't be used.">
				<div className="flex flex-col gap-4 text-sm">
					<p role="alert" className="text-destructive">
						{errorMessage(new ApiError(400, "invalid_token", ""))}
					</p>
					<Link
						to="/forgot-password"
						className="underline underline-offset-4 max-md:-my-2.5 max-md:inline-block max-md:py-2.5"
					>
						Request a new link
					</Link>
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
		resolver: zodResolver(resetSchema),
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
						<p role="alert" className="text-sm text-destructive">
							{errorMessage(resetPassword.error)}
						</p>
					)}
					<Button type="submit" disabled={resetPassword.isPending}>
						{resetPassword.isPending ? "Saving…" : "Reset password"}
					</Button>
				</FieldGroup>
			</form>
		</AuthCard>
	)
}
