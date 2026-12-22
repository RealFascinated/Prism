import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { Controller, useForm } from "react-hook-form"
import { z } from "zod"
import { OptionSelect } from "@/components/option-select"
import { FormDialog } from "@/components/form-dialog"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { Textarea } from "@/components/ui/textarea"
import { api } from "@/lib/api"
import { toApiError } from "@/lib/api-error"
import { queryKeys } from "@/lib/queries/keys"

const originPattern = /^https?:\/\/[a-z0-9.-]+(:[0-9]{1,5})?$/
const maxOrigins = 20

const kindOptions = {
	SECRET: "Secret (servers)",
	PUBLIC: "Public (browsers)",
}

const schema = z
	.object({
		name: z
			.string()
			.trim()
			.min(1, "Enter a name.")
			.max(100, "Use at most 100 characters."),
		kind: z.enum(["SECRET", "PUBLIC"]),
		origins: z.string(),
	})
	.superRefine((values, context) => {
		if (values.kind !== "PUBLIC") {
			return
		}
		const origins = parseOrigins(values.origins)
		if (origins.length === 0) {
			context.addIssue({
				code: "custom",
				path: ["origins"],
				message: "Add at least one origin.",
			})
			return
		}
		if (origins.length > maxOrigins) {
			context.addIssue({
				code: "custom",
				path: ["origins"],
				message: `Use at most ${maxOrigins} origins.`,
			})
			return
		}
		const invalid = origins.find(
			(origin) => origin.length > 255 || !originPattern.test(origin)
		)
		if (invalid) {
			context.addIssue({
				code: "custom",
				path: ["origins"],
				message: `"${invalid}" is not valid. Use an origin like https://example.com, lowercase and without a path.`,
			})
		}
	})
type Values = z.infer<typeof schema>

function parseOrigins(text: string) {
	return [
		...new Set(
			text
				.split(/[\s,]+/)
				.map((origin) => origin.trim())
				.filter(Boolean)
		),
	]
}

export type CreateApiKeyDialogProps = {
	projectId: string
	open: boolean
	onOpenChange: (open: boolean) => void
	onCreated: (key: string) => void
	/** Name prefilled when the dialog opens. */
	defaultName?: string
	/** Key type preselected when the dialog opens. */
	defaultKind?: "SECRET" | "PUBLIC"
}

/**
 * Creates a project API key and hands the full secret to the caller once, since the API never
 * returns it again.
 */
export function CreateApiKeyDialog({
	projectId,
	open,
	onOpenChange,
	onCreated,
	defaultName = "",
	defaultKind = "SECRET",
}: CreateApiKeyDialogProps) {
	const queryClient = useQueryClient()
	const form = useForm<Values>({
		resolver: zodResolver(schema),
		defaultValues: { name: defaultName, kind: defaultKind, origins: "" },
	})
	const kind = form.watch("kind")
	const { errors } = form.formState

	const mutation = useMutation({
		mutationFn: async (values: Values) => {
			const { data, error, response } = await api.POST(
				"/api/v1/projects/{projectId}/api-keys",
				{
					params: { path: { projectId } },
					body: {
						name: values.name,
						kind: values.kind,
						allowedOrigins:
							values.kind === "PUBLIC" ? parseOrigins(values.origins) : [],
					},
				}
			)
			if (!data) {
				throw toApiError(error, response)
			}
			return data
		},
		onSuccess: async (created) => {
			await queryClient.invalidateQueries({
				queryKey: queryKeys.apiKeys(projectId),
			})
			form.reset()
			onOpenChange(false)
			onCreated(created.key)
		},
	})

	return (
		<FormDialog
			open={open}
			onOpenChange={onOpenChange}
			onClose={() => {
				form.reset()
				mutation.reset()
			}}
			title="Create API key"
			description="Use a secret key on servers. Use a public key in browsers."
			onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
			error={mutation.error}
			pending={mutation.isPending}
			submitLabel="Create API key"
			pendingLabel="Creating…"
		>
			<Field data-invalid={!!errors.name}>
				<FieldLabel htmlFor="key-name">Name</FieldLabel>
				<Input
					id="key-name"
					autoComplete="off"
					placeholder="Production backend"
					aria-invalid={!!errors.name}
					{...form.register("name")}
				/>
				<FieldError errors={[errors.name]} />
			</Field>
			<Field>
				<FieldLabel htmlFor="key-kind">Type</FieldLabel>
				<Controller
					control={form.control}
					name="kind"
					render={({ field }) => (
						<OptionSelect
							id="key-kind"
							className="w-full"
							value={field.value}
							options={kindOptions}
							onValueChange={field.onChange}
						/>
					)}
				/>
			</Field>
			{kind === "PUBLIC" && (
				<Field data-invalid={!!errors.origins}>
					<FieldLabel htmlFor="key-origins">Allowed origins</FieldLabel>
					<Textarea
						id="key-origins"
						aria-describedby={
							errors.origins
								? "key-origins-help key-origins-error"
								: "key-origins-help"
						}
						rows={3}
						placeholder="https://example.com"
						aria-invalid={!!errors.origins}
						{...form.register("origins")}
					/>
					<FieldDescription id="key-origins-help">
						One per line, like https://example.com. No paths. Up to {maxOrigins}
						.
					</FieldDescription>
					<FieldError id="key-origins-error" errors={[errors.origins]} />
				</Field>
			)}
		</FormDialog>
	)
}
