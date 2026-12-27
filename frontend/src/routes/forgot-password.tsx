import { useMutation } from "@tanstack/react-query"
import { createFileRoute } from "@tanstack/react-router"
import { AuthCard } from "@/components/auth/auth-card"
import { AuthLink } from "@/components/auth/auth-link"
import { EmailForm } from "@/components/auth/email-form"
import { api } from "@/lib/http/api"
import { requireOk } from "@/lib/http/api-request"
import { pageTitle } from "@/lib/page-title"

export const Route = createFileRoute("/forgot-password")({
	head: () => ({ meta: [{ title: pageTitle("Forgot password") }] }),
	component: ForgotPasswordPage,
})

function ForgotPasswordPage() {
	const forgotPassword = useMutation({
		mutationFn: async (email: string) => {
			requireOk(
				await api.POST("/api/v1/auth/forgot-password", { body: { email } })
			)
		},
	})

	return (
		<AuthCard
			title="Forgot password"
			description={
				forgotPassword.isSuccess
					? "Check your email."
					: "Enter your email to get a reset link."
			}
		>
			{forgotPassword.isSuccess ? (
				<div className="flex flex-col gap-4 text-sm">
					<p role="status">If an account exists, we've sent a link.</p>
					<AuthLink to="/login">Back to log in</AuthLink>
				</div>
			) : (
				<EmailForm
					submitLabel="Send reset link"
					isPending={forgotPassword.isPending}
					error={forgotPassword.error}
					onSubmit={(email) => forgotPassword.mutate(email)}
				/>
			)}
		</AuthCard>
	)
}
