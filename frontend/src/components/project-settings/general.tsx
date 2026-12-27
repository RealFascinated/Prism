import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import { toast } from "sonner"
import { z } from "zod"
import type { components } from "@/api/schema"
import { FormMessage } from "@/components/shared/form-message"
import { IconField } from "@/components/project-settings/icon-field"
import { SettingsSection } from "@/components/shared/settings-section"
import { Button } from "@/components/ui/button"
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { api } from "@/lib/http/api"
import { requireOk } from "@/lib/http/api-request"
import { errorMessage } from "@/lib/http/api-error"
import { nameSchema, slugSchema } from "@/lib/format/slug"
import { queryKeys } from "@/lib/queries/keys"

const schema = z.object({
	name: nameSchema,
	slug: slugSchema,
	retentionDays: z
		.number({ error: "Enter a number of days." })
		.int("Enter a whole number of days.")
		.min(1, "Use at least 1 day.")
		.max(1825, "Use at most 1825 days."),
})
type Values = z.infer<typeof schema>

type GeneralSectionProps = {
	orgSlug: string
	project: components["schemas"]["ProjectResponse"]
	canEdit: boolean
}

export function GeneralSection({
	orgSlug,
	project,
	canEdit,
}: GeneralSectionProps) {
	const { id: projectId, name, slug, retentionDays } = project
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const form = useForm<Values>({
		resolver: zodResolver(schema),
		values: { name, slug, retentionDays },
	})
	const { errors, isDirty } = form.formState

	const mutation = useMutation({
		mutationFn: async (values: Values) => {
			requireOk(
				await api.PATCH("/api/v1/projects/{projectId}", {
					params: { path: { projectId } },
					body: values,
				})
			)
			return values
		},
		onSuccess: async (values) => {
			await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
			toast.success("Project saved.")
			if (values.slug !== slug) {
				await navigate({
					to: "/$orgSlug/$projectSlug/settings",
					params: { orgSlug, projectSlug: values.slug },
					search: { section: "general" },
					replace: true,
				})
			}
		},
	})

	return (
		<SettingsSection title="General">
			<IconField project={project} canEdit={canEdit} />
			<form
				noValidate
				className="max-w-md"
				onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
			>
				<FieldGroup>
					<Field data-invalid={!!errors.name}>
						<FieldLabel htmlFor="project-name">Name</FieldLabel>
						<Input
							id="project-name"
							autoComplete="off"
							disabled={!canEdit}
							aria-invalid={!!errors.name}
							{...form.register("name")}
						/>
						<FieldError errors={[errors.name]} />
					</Field>
					<Field data-invalid={!!errors.slug}>
						<FieldLabel htmlFor="project-slug">Slug</FieldLabel>
						<Input
							id="project-slug"
							autoComplete="off"
							disabled={!canEdit}
							aria-invalid={!!errors.slug}
							{...form.register("slug")}
						/>
						<FieldDescription>
							Used in the project address. Changing it changes the link.
						</FieldDescription>
						<FieldError errors={[errors.slug]} />
					</Field>
					<Field data-invalid={!!errors.retentionDays}>
						<FieldLabel htmlFor="project-retention">
							Keep events for (days)
						</FieldLabel>
						<Input
							id="project-retention"
							type="number"
							inputMode="numeric"
							min={1}
							max={1825}
							disabled={!canEdit}
							aria-invalid={!!errors.retentionDays}
							{...form.register("retentionDays", { valueAsNumber: true })}
						/>
						<FieldDescription>
							Older events are deleted, including existing ones if you lower
							this. Between 1 and 1825 days.
						</FieldDescription>
						<FieldError errors={[errors.retentionDays]} />
					</Field>
					{mutation.error && (
						<FormMessage message={errorMessage(mutation.error)} />
					)}
					{canEdit && (
						<div>
							<Button type="submit" disabled={!isDirty || mutation.isPending}>
								{mutation.isPending ? "Saving…" : "Save changes"}
							</Button>
						</div>
					)}
				</FieldGroup>
			</form>
		</SettingsSection>
	)
}
