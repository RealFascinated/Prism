import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { createFileRoute, useRouter } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import { z } from "zod"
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
import {
	ApiError,
	errorMessage,
	invalidLinkMessage,
	toApiError,
} from "@/lib/http/api-error"
import { requireData, requireOk } from "@/lib/http/api-request"
import { passwordSchema } from "@/lib/account/auth-schemas"
import { acceptInvitePath } from "@/lib/account/invites"
import { pageTitle } from "@/lib/page-title"
import { currentUserQuery } from "@/lib/queries/workspace/auth"
import { orgsQuery } from "@/lib/queries/workspace/orgs"
import { loginUrl, tokenSearchSchema } from "@/lib/account/session"

const newAccountSchema = z.object({
	name: z.string().trim().max(100, "Name must be 100 characters or fewer."),
	password: passwordSchema,
})
type NewAccountValues = z.infer<typeof newAccountSchema>

export const Route = createFileRoute("/accept-invite")({
	validateSearch: tokenSearchSchema,
	loaderDeps: ({ search }) => ({ token: search.token }),
	loader: async ({ context, deps }) => {
		if (!deps.token) {
			return { preview: undefined, user: null, error: undefined }
		}
		const user = await context.queryClient.fetchQuery(currentUserQuery)
		const { data, error, response } = await api.GET(
			"/api/v1/auth/accept-invite",
			{ params: { query: { token: deps.token } } }
		)
		if (!data) {
			return { preview: undefined, user, error: toApiError(error, response) }
		}
		return { preview: data, user, error: undefined }
	},
	head: () => ({ meta: [{ title: pageTitle("Join") }] }),
	component: AcceptInvitePage,
})

function AcceptInvitePage() {
	const { token } = Route.useSearch()
	const { preview, user, error } = Route.useLoaderData()

	if (!token || !preview) {
		return (
			<AuthCard title="Join" description="This invite can't be used.">
				<FormMessage
					message={token ? errorMessage(error) : invalidLinkMessage}
				/>
			</AuthCard>
		)
	}

	const organisation = preview.orgName
	const title = preview.invitedByName
		? `${preview.invitedByName} invited you to ${organisation}`
		: `You're invited to ${organisation}`
	const email = preview.email

	return (
		<AuthCard title={title} description={`Joining as ${email}.`}>
			{preview.hasAccount ? (
				<ExistingAccountForm
					token={token}
					organisation={organisation}
					email={email}
					signedInEmail={user?.email}
				/>
			) : (
				<NewAccountForm token={token} />
			)}
		</AuthCard>
	)
}

/** Clears cached queries, then opens the joined organisation, or the home page when it is no longer listed. */
function useEnterOrganisation() {
	const router = useRouter()
	const queryClient = useQueryClient()
	return async (orgId: string | undefined) => {
		queryClient.clear()
		const orgs = await queryClient.fetchQuery(orgsQuery)
		const org = orgs.find((candidate) => candidate.id === orgId)
		if (org) {
			await router.navigate({
				to: "/$orgSlug",
				params: { orgSlug: org.slug },
			})
		} else {
			await router.navigate({ to: "/" })
		}
	}
}

function NewAccountForm({ token }: { token: string }) {
	const enterOrganisation = useEnterOrganisation()
	const form = useForm<NewAccountValues>({
		resolver: zodResolver(newAccountSchema),
		defaultValues: { name: "", password: "" },
	})

	const accept = useMutation({
		mutationFn: async (values: NewAccountValues) => {
			const data = requireData(
				await api.POST("/api/v1/auth/accept-invite", {
					body: {
						token,
						password: values.password,
						name: values.name || undefined,
					},
				})
			)
			return data
		},
		onSuccess: (data) => enterOrganisation(data.orgId),
	})

	const errors = form.formState.errors

	return (
		<form
			method="post"
			noValidate
			onSubmit={form.handleSubmit((values) => accept.mutate(values))}
		>
			<FieldGroup>
				<Field data-invalid={!!errors.name}>
					<FieldLabel htmlFor="name">Name (optional)</FieldLabel>
					<Input
						id="name"
						autoComplete="name"
						aria-invalid={!!errors.name}
						{...form.register("name")}
					/>
					<FieldError errors={[errors.name]} />
				</Field>
				<Field data-invalid={!!errors.password}>
					<FieldLabel htmlFor="password">Password</FieldLabel>
					<Input
						id="password"
						type="password"
						autoComplete="new-password"
						aria-invalid={!!errors.password}
						{...form.register("password")}
					/>
					<FieldError errors={[errors.password]} />
				</Field>
				{accept.error && <FormMessage message={errorMessage(accept.error)} />}
				<Button type="submit" disabled={accept.isPending}>
					{accept.isPending ? "Joining…" : "Create account and join"}
				</Button>
			</FieldGroup>
		</form>
	)
}

type ExistingAccountFormProps = {
	token: string
	organisation: string
	email: string
	signedInEmail: string | undefined
}

function ExistingAccountForm({
	token,
	organisation,
	email,
	signedInEmail,
}: ExistingAccountFormProps) {
	const enterOrganisation = useEnterOrganisation()
	const loginHref = loginUrl(acceptInvitePath(token))

	const accept = useMutation({
		mutationFn: async () =>
			requireData(
				await api.POST("/api/v1/auth/accept-invite", { body: { token } })
			),
		onSuccess: (data) => enterOrganisation(data.orgId),
	})

	const switchAccount = useMutation({
		mutationFn: async () => requireOk(await api.POST("/api/v1/auth/logout")),
		onSuccess: () => {
			window.location.assign(loginHref)
		},
	})

	const wrongAccount =
		accept.error instanceof ApiError && accept.error.code === "wrong_account"
	const needsSignIn =
		!signedInEmail ||
		(accept.error instanceof ApiError &&
			accept.error.code === "sign_in_required")

	if (needsSignIn || wrongAccount) {
		return (
			<div className="flex flex-col gap-4 text-sm">
				{wrongAccount && (
					<p className="text-sm text-muted-foreground">
						Log in with {email} to accept.
					</p>
				)}
				{wrongAccount ? (
					<Button
						disabled={switchAccount.isPending}
						onClick={() => switchAccount.mutate()}
					>
						Log out and log in
					</Button>
				) : (
					<Button nativeButton={false} render={<a href={loginHref} />}>
						Log in to join
					</Button>
				)}
			</div>
		)
	}

	return (
		<div className="flex flex-col gap-4">
			{accept.error && <FormMessage message={errorMessage(accept.error)} />}
			<Button disabled={accept.isPending} onClick={() => accept.mutate()}>
				{accept.isPending ? "Joining…" : `Join ${organisation}`}
			</Button>
			{accept.error && (
				<AuthLink to="/" className="text-sm">
					Go to Prism
				</AuthLink>
			)}
		</div>
	)
}
