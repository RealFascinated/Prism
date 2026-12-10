import { useMutation } from "@tanstack/react-query"
import { Link, createFileRoute } from "@tanstack/react-router"
import { AuthCard } from "@/components/auth-card"
import { EmailForm } from "@/components/email-form"
import { api } from "@/lib/api"
import { toApiError } from "@/lib/api-error"

export const Route = createFileRoute("/forgot-password")({
	head: () => ({ meta: [{ title: "Forgot password · Prism" }] }),
	component: ForgotPasswordPage,
})

function ForgotPasswordPage() {
	const forgotPassword = useMutation({
		mutationFn: async (email: string) => {
			const { error, response } = await api.POST(
				"/api/v1/auth/forgot-password",
				{ body: { email } }
			)
			if (!response.ok) {
				throw toApiError(error, response)
			}
		},
	})

	return (
		<AuthCard
			title="Forgot password"
			description="Enter your email to get a reset link."
		>
			{forgotPassword.isSuccess ? (
				<div className="flex flex-col gap-4 text-sm">
					<p role="status">If an account exists, we've sent a link.</p>
					<Link
						to="/login"
						className="underline underline-offset-4 max-md:-my-2.5 max-md:inline-block max-md:py-2.5"
					>
						Back to log in
					</Link>
				</div>
			) : (
				<EmailForm
					submitLabel="Send reset link"
					pendingLabel="Sending…"
					isPending={forgotPassword.isPending}
					error={forgotPassword.error}
					onSubmit={(email) => forgotPassword.mutate(email)}
				/>
			)}
		</AuthCard>
	)
}
