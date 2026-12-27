import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { createFileRoute, redirect, useRouter } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { AuthCard } from "@/components/auth/auth-card"
import { FormMessage } from "@/components/shared/form-message"
import { Button } from "@/components/ui/button"
import { FieldGroup } from "@/components/ui/field"
import { TextField } from "@/components/shared/text-field"
import { api } from "@/lib/http/api"
import { emailSchema, passwordSchema } from "@/lib/account/auth-schemas"
import { errorMessage } from "@/lib/http/api-error"
import { requireOk } from "@/lib/http/api-request"
import { pageTitle } from "@/lib/page-title"
import { setupStatusQuery } from "@/lib/queries/workspace/auth"

const setupSchema = z.object({
	displayName: z
		.string()
		.trim()
		.min(1, "Enter your name.")
		.max(100, "Name must be 100 characters or fewer."),
	email: emailSchema,
	password: passwordSchema,
})
type SetupValues = z.infer<typeof setupSchema>

export const Route = createFileRoute("/setup")({
	beforeLoad: async ({ context }) => {
		if (!(await context.queryClient.fetchQuery(setupStatusQuery))) {
			throw redirect({ to: "/login" })
		}
	},
	head: () => ({ meta: [{ title: pageTitle("Set up") }] }),
	component: SetupPage,
})

function SetupPage() {
	const router = useRouter()
	const queryClient = useQueryClient()
	const form = useForm<SetupValues>({
		resolver: zodResolver(setupSchema),
		defaultValues: { displayName: "", email: "", password: "" },
	})

	const setup = useMutation({
		mutationFn: async (values: SetupValues) => {
			requireOk(
				await api.POST("/api/v1/setup", {
					body: values,
				})
			)
		},
		onSuccess: async () => {
			queryClient.clear()
			await router.navigate({ to: "/login" })
		},
	})

	const errors = form.formState.errors

	return (
		<AuthCard
			title="Create your account"
			description="This account will be the admin."
		>
			<form
				method="post"
				noValidate
				onSubmit={form.handleSubmit((values) => setup.mutate(values))}
			>
				<FieldGroup>
					<TextField
						id="displayName"
						label="Name"
						error={errors.displayName}
						autoComplete="name"
						{...form.register("displayName")}
					/>
					<TextField
						id="email"
						label="Email"
						error={errors.email}
						type="email"
						autoComplete="email"
						{...form.register("email")}
					/>
					<TextField
						id="password"
						label="Password"
						error={errors.password}
						type="password"
						autoComplete="new-password"
						{...form.register("password")}
					/>
					{setup.error && <FormMessage message={errorMessage(setup.error)} />}
					<Button type="submit" disabled={setup.isPending}>
						{setup.isPending ? "Creating…" : "Create account"}
					</Button>
				</FieldGroup>
			</form>
		</AuthCard>
	)
}
