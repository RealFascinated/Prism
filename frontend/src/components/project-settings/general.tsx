import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import { toast } from "sonner"
import { z } from "zod"
import { FormMessage } from "@/components/shared/form-message"
import { IconField } from "@/components/project-settings/icon-field"
import { SettingsSection } from "@/components/shared/settings-section"
import { Button } from "@/components/ui/button"
import { FieldGroup } from "@/components/ui/field"
import { TextField } from "@/components/shared/text-field"
import { api } from "@/lib/http/api"
import { requireOk } from "@/lib/http/api-request"
import { errorMessage } from "@/lib/http/api-error"
import type { Project } from "@/lib/project/entities"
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
	project: Project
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
					<TextField
						id="project-name"
						label="Name"
						error={errors.name}
						autoComplete="off"
						disabled={!canEdit}
						{...form.register("name")}
					/>
					<TextField
						id="project-slug"
						label="Slug"
						error={errors.slug}
						description="Used in the project address. Changing it changes the link."
						autoComplete="off"
						disabled={!canEdit}
						{...form.register("slug")}
					/>
					<TextField
						id="project-retention"
						label="Keep events for (days)"
						error={errors.retentionDays}
						description="Older events are deleted, including existing ones if you lower this. Between 1 and 1825 days."
						type="number"
						inputMode="numeric"
						min={1}
						max={1825}
						disabled={!canEdit}
						{...form.register("retentionDays", { valueAsNumber: true })}
					/>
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
