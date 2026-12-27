import { skipToken, useQuery } from "@tanstack/react-query"
import { createFileRoute } from "@tanstack/react-router"
import { AuthCard } from "@/components/auth/auth-card"
import { AuthLink } from "@/components/auth/auth-link"
import { EmailForm } from "@/components/auth/email-form"
import { FormMessage } from "@/components/shared/form-message"
import { api } from "@/lib/http/api"
import { errorMessage, invalidLinkMessage } from "@/lib/http/api-error"
import { requireOk } from "@/lib/http/api-request"
import { pageTitle } from "@/lib/page-title"
import { tokenSearchSchema } from "@/lib/account/session"
import { useResendVerification } from "@/lib/account/use-resend-verification"

export const Route = createFileRoute("/verify-email")({
	validateSearch: tokenSearchSchema,
	head: () => ({ meta: [{ title: pageTitle("Verify email") }] }),
	component: VerifyEmailPage,
})

function VerifyEmailPage() {
	const { token } = Route.useSearch()
	const verification = useQuery({
		queryKey: ["verify-email", token],
		// Without a token there is nothing to verify, so no request is sent and the invalid-link state shows.
		queryFn: token
			? async () => {
					requireOk(
						await api.POST("/api/v1/auth/verify-email", {
							body: { token },
						})
					)
					return true
				}
			: skipToken,
		retry: false,
		staleTime: Infinity,
		gcTime: Infinity,
	})
	const resend = useResendVerification()

	if (verification.isSuccess) {
		return (
			<AuthCard title="Email verified" description="Your email is confirmed.">
				<AuthLink to="/login" className="text-sm">
					Log in
				</AuthLink>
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
				<FormMessage
					message={
						verification.error
							? errorMessage(verification.error)
							: invalidLinkMessage
					}
				/>
				{resend.isSuccess ? (
					<p role="status" className="text-sm">
						If an account exists, we've sent a link.
					</p>
				) : (
					<EmailForm
						submitLabel="Resend verification email"
						isPending={resend.isPending}
						error={resend.error}
						onSubmit={(email) => resend.mutate(email)}
					/>
				)}
			</div>
		</AuthCard>
	)
}
