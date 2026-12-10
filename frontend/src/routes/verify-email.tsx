import { useQuery } from "@tanstack/react-query"
import { Link, createFileRoute } from "@tanstack/react-router"
import { AuthCard } from "@/components/auth-card"
import { EmailForm } from "@/components/email-form"
import { api } from "@/lib/api"
import { ApiError, errorMessage, toApiError } from "@/lib/api-error"
import { tokenSearchSchema } from "@/lib/session"
import { useResendVerification } from "@/lib/use-resend-verification"

export const Route = createFileRoute("/verify-email")({
	validateSearch: tokenSearchSchema,
	head: () => ({ meta: [{ title: "Verify email · Prism" }] }),
	component: VerifyEmailPage,
})

function VerifyEmailPage() {
	const { token } = Route.useSearch()
	const verification = useQuery({
		queryKey: ["verify-email", token],
		queryFn: async () => {
			const { error, response } = await api.POST("/api/v1/auth/verify-email", {
				body: { token: token ?? "" },
			})
			if (!response.ok) {
				throw toApiError(error, response)
			}
			return true
		},
		enabled: !!token,
		retry: false,
		staleTime: Infinity,
		gcTime: Infinity,
	})
	const resend = useResendVerification()

	if (verification.isSuccess) {
		return (
			<AuthCard title="Email verified" description="Your email is confirmed.">
				<Link
					to="/login"
					className="text-sm underline underline-offset-4 max-md:-my-2.5 max-md:inline-block max-md:py-2.5"
				>
					Log in
				</Link>
			</AuthCard>
		)
	}

	if (token && !verification.isError) {
		return (
			<AuthCard title="Verify email" description="Verifying your email…">
				<p role="status" className="text-sm text-muted-foreground">
					Please wait.
				</p>
			</AuthCard>
		)
	}

	return (
		<AuthCard title="Verify email" description="Get a new verification link.">
			<div className="flex flex-col gap-4">
				<p role="alert" className="text-sm text-destructive">
					{errorMessage(
						verification.error ?? new ApiError(400, "invalid_token", "")
					)}
				</p>
				{resend.isSuccess ? (
					<p role="status" className="text-sm">
						If an account exists, we've sent a link.
					</p>
				) : (
					<EmailForm
						submitLabel="Resend verification email"
						pendingLabel="Sending…"
						isPending={resend.isPending}
						error={resend.error}
						onSubmit={(email) => resend.mutate(email)}
					/>
				)}
			</div>
		</AuthCard>
	)
}
