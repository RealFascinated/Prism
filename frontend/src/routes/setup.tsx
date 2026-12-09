import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { createFileRoute, redirect, useRouter } from "@tanstack/react-router"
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
import { errorMessage, toApiError } from "@/lib/api-error"
import { setupStatusQuery } from "@/lib/queries/auth"

const setupSchema = z.object({
	displayName: z
		.string()
		.trim()
		.min(1, "Enter your name.")
		.max(100, "Name must be 100 characters or fewer."),
	email: z
		.string()
		.max(254, "Email is too long.")
		.pipe(z.email("Enter a valid email.")),
	password: z
		.string()
		.min(10, "Password must be at least 10 characters.")
		.max(128, "Password must be 128 characters or fewer."),
})
type SetupValues = z.infer<typeof setupSchema>

export const Route = createFileRoute("/setup")({
	beforeLoad: async ({ context }) => {
		if (!(await context.queryClient.fetchQuery(setupStatusQuery))) {
			throw redirect({ to: "/login" })
		}
	},
	head: () => ({ meta: [{ title: "Set up · Prism" }] }),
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
			const { error, response } = await api.POST("/api/v1/setup", {
				body: values,
			})
			if (!response.ok) {
				throw toApiError(error, response)
			}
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
				noValidate
				onSubmit={form.handleSubmit((values) => setup.mutate(values))}
			>
				<FieldGroup>
					<Field data-invalid={!!errors.displayName}>
						<FieldLabel htmlFor="displayName">Name</FieldLabel>
						<Input
							id="displayName"
							autoComplete="name"
							aria-invalid={!!errors.displayName}
							{...form.register("displayName")}
						/>
						<FieldError errors={[errors.displayName]} />
					</Field>
					<Field data-invalid={!!errors.email}>
						<FieldLabel htmlFor="email">Email</FieldLabel>
						<Input
							id="email"
							type="email"
							autoComplete="email"
							aria-invalid={!!errors.email}
							{...form.register("email")}
						/>
						<FieldError errors={[errors.email]} />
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
					{setup.error && (
						<p role="alert" className="text-sm text-destructive">
							{errorMessage(setup.error)}
						</p>
					)}
					<Button type="submit" disabled={setup.isPending}>
						{setup.isPending ? "Creating…" : "Create account"}
					</Button>
				</FieldGroup>
			</form>
		</AuthCard>
	)
}
