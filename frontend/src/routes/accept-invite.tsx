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
import { requireData, requireOk } from "@/lib/api-request"
import { acceptInvitePath } from "@/lib/invites"
import { currentUserQuery } from "@/lib/queries/auth"
import { orgsQuery } from "@/lib/queries/orgs"
import { loginUrl, tokenSearchSchema } from "@/lib/session"

const newAccountSchema = z.object({
	name: z.string().trim().max(100, "Name must be 100 characters or fewer."),
	password: z
		.string()
		.min(10, "Password must be at least 10 characters.")
		.max(128, "Password must be 128 characters or fewer."),
})
type NewAccountValues = z.infer<typeof newAccountSchema>

export const Route = createFileRoute("/accept-invite")({
	validateSearch: tokenSearchSchema,
	loaderDeps: ({ search }) => ({ token: search.token }),
	loader: async ({ context, deps }) => {
		if (!deps.token) {
			return { preview: undefined, user: null, error: invalidLink }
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
	head: () => ({ meta: [{ title: "Join · Prism" }] }),
	component: AcceptInvitePage,
})

const invalidLink = new ApiError(400, "invalid_token", "")

function AcceptInvitePage() {
	const { token } = Route.useSearch()
	const { preview, user, error } = Route.useLoaderData()

	if (!token || !preview) {
		return (
			<AuthCard title="Join" description="This invite can't be used.">
				<p role="alert" className="text-sm text-destructive">
					{errorMessage(error)}
				</p>
			</AuthCard>
		)
	}

	const organisation = preview.orgName ?? ""
	const title = preview.invitedByName
		? `${preview.invitedByName} invited you to ${organisation}`
		: `You're invited to ${organisation}`
	const email = preview.email ?? ""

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

/** Sends the visitor into the organisation they just joined. */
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
			const { data, error, response } = await api.POST(
				"/api/v1/auth/accept-invite",
				{
					body: {
						token,
						password: values.password,
						name: values.name || undefined,
					},
				}
			)
			if (!data) {
				throw toApiError(error, response)
			}
			return data
		},
		onSuccess: (data) => enterOrganisation(data.orgId),
	})

	const errors = form.formState.errors

	return (
		<form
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
				{accept.error && (
					<p role="alert" className="text-sm text-destructive">
						{errorMessage(accept.error)}
					</p>
				)}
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
					<p role="alert" className="text-destructive">
						Sign in with {email} to accept.
					</p>
				)}
				{wrongAccount ? (
					<Button
						disabled={switchAccount.isPending}
						onClick={() => switchAccount.mutate()}
					>
						Log out and sign in
					</Button>
				) : (
					<Button render={<a href={loginHref} />}>Log in to join</Button>
				)}
			</div>
		)
	}

	return (
		<div className="flex flex-col gap-4">
			{accept.error && (
				<p role="alert" className="text-sm text-destructive">
					{errorMessage(accept.error)}
				</p>
			)}
			<Button disabled={accept.isPending} onClick={() => accept.mutate()}>
				{accept.isPending ? "Joining…" : `Join ${organisation}`}
			</Button>
			{accept.error && (
				<Link
					to="/"
					className="text-sm underline underline-offset-4 max-md:-my-2.5 max-md:inline-block max-md:py-2.5"
				>
					Go to Prism
				</Link>
			)}
		</div>
	)
}
