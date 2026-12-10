import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import {
	Link,
	createFileRoute,
	redirect,
	useRouter,
} from "@tanstack/react-router"
import { useState } from "react"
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
import { currentUserQuery, setupStatusQuery } from "@/lib/queries/auth"
import { loginSearchSchema } from "@/lib/session"
import { TwoFactorStep } from "@/components/two-factor-step"
import { twoFactorChallengeToken } from "@/lib/two-factor"
import { useResendVerification } from "@/lib/use-resend-verification"

const loginSchema = z.object({
	email: z.string().min(1, "Enter your email.").max(254, "Email is too long."),
	password: z
		.string()
		.min(1, "Enter your password.")
		.max(128, "Password is too long."),
})
type LoginValues = z.infer<typeof loginSchema>

export const Route = createFileRoute("/login")({
	validateSearch: loginSearchSchema,
	beforeLoad: async ({ context, search }) => {
		if (await context.queryClient.fetchQuery(setupStatusQuery)) {
			throw redirect({ to: "/setup" })
		}
		if (await context.queryClient.fetchQuery(currentUserQuery)) {
			if (search.redirect) {
				throw redirect({ href: search.redirect })
			}
			throw redirect({ to: "/" })
		}
	},
	head: () => ({ meta: [{ title: "Log in · Prism" }] }),
	component: LoginPage,
})

function LoginPage() {
	const router = useRouter()
	const { redirect: returnPath, notice } = Route.useSearch()
	const queryClient = useQueryClient()
	const form = useForm<LoginValues>({
		resolver: zodResolver(loginSchema),
		defaultValues: { email: "", password: "" },
	})

	const [challengeToken, setChallengeToken] = useState<string>()
	const [expiredNotice, setExpiredNotice] = useState<string>()

	async function finishLogin() {
		queryClient.clear()
		if (returnPath) {
			await router.navigate({ href: returnPath })
		} else {
			await router.navigate({ to: "/" })
		}
	}

	const login = useMutation({
		mutationFn: async (values: LoginValues) => {
			const { data, error, response } = await api.POST("/api/v1/auth/login", {
				body: values,
			})
			if (!response.ok) {
				throw toApiError(error, response)
			}
			return twoFactorChallengeToken(data)
		},
		onSuccess: async (token) => {
			if (token) {
				setExpiredNotice(undefined)
				setChallengeToken(token)
				return
			}
			await finishLogin()
		},
	})

	const resend = useResendVerification()
	const emailNotVerified =
		login.error instanceof ApiError && login.error.code === "email_not_verified"

	if (challengeToken) {
		return (
			<AuthCard
				title="Two-factor authentication"
				description="Enter the code from your authenticator app."
			>
				<TwoFactorStep
					challengeToken={challengeToken}
					onSuccess={finishLogin}
					onRestart={(message) => {
						setChallengeToken(undefined)
						setExpiredNotice(message)
						form.setValue("password", "")
						login.reset()
					}}
				/>
			</AuthCard>
		)
	}

	return (
		<AuthCard title="Log in" description="Use your email and password.">
			<form
				noValidate
				onSubmit={form.handleSubmit((values) => login.mutate(values))}
			>
				<FieldGroup>
					{notice === "password-reset" && (
						<p role="status" className="text-sm">
							Password updated. Log in with your new password.
						</p>
					)}
					{expiredNotice && (
						<p role="alert" className="text-sm text-destructive">
							{expiredNotice}
						</p>
					)}
					<Field data-invalid={!!form.formState.errors.email}>
						<FieldLabel htmlFor="email">Email</FieldLabel>
						<Input
							id="email"
							type="email"
							autoComplete="email"
							aria-invalid={!!form.formState.errors.email}
							{...form.register("email")}
						/>
						<FieldError errors={[form.formState.errors.email]} />
					</Field>
					<Field data-invalid={!!form.formState.errors.password}>
						<div className="flex items-center justify-between">
							<FieldLabel htmlFor="password">Password</FieldLabel>
							<Link
								to="/forgot-password"
								className="text-sm underline underline-offset-4 max-md:-my-2.5 max-md:inline-block max-md:py-2.5"
							>
								Forgot password?
							</Link>
						</div>
						<Input
							id="password"
							type="password"
							autoComplete="current-password"
							aria-invalid={!!form.formState.errors.password}
							{...form.register("password")}
						/>
						<FieldError errors={[form.formState.errors.password]} />
					</Field>
					{login.error && (
						<p role="alert" className="text-sm text-destructive">
							{errorMessage(login.error)}
						</p>
					)}
					{emailNotVerified &&
						(resend.isSuccess ? (
							<p role="status" className="text-sm">
								If an account exists, we've sent a link.
							</p>
						) : (
							<Button
								type="button"
								variant="outline"
								disabled={resend.isPending}
								onClick={() => resend.mutate(form.getValues("email"))}
							>
								{resend.isPending ? "Sending…" : "Resend verification email"}
							</Button>
						))}
					{resend.error && (
						<p role="alert" className="text-sm text-destructive">
							{errorMessage(resend.error)}
						</p>
					)}
					<Button type="submit" disabled={login.isPending}>
						{login.isPending ? "Logging in…" : "Log in"}
					</Button>
				</FieldGroup>
			</form>
		</AuthCard>
	)
}
