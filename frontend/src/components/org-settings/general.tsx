import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useNavigate } from "@tanstack/react-router"
import { useForm } from "react-hook-form"
import { toast } from "sonner"
import { z } from "zod"
import { FormMessage } from "@/components/shared/form-message"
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
import { errorMessage } from "@/lib/http/api-error"
import { requireOk } from "@/lib/http/api-request"
import { nameSchema, slugSchema } from "@/lib/format/slug"
import { queryKeys } from "@/lib/queries/keys"

const schema = z.object({ name: nameSchema, slug: slugSchema })
type Values = z.infer<typeof schema>

type GeneralSectionProps = {
	orgId: string
	name: string
	slug: string
	canEdit: boolean
}

export function OrgGeneralSection({
	orgId,
	name,
	slug,
	canEdit,
}: GeneralSectionProps) {
	const queryClient = useQueryClient()
	const navigate = useNavigate()
	const form = useForm<Values>({
		resolver: zodResolver(schema),
		values: { name, slug },
	})
	const { errors, isDirty } = form.formState

	const mutation = useMutation({
		mutationFn: async (values: Values) => {
			requireOk(
				await api.PATCH("/api/v1/orgs/{orgId}", {
					params: { path: { orgId } },
					body: values,
				})
			)
			return values
		},
		onSuccess: async (values) => {
			await queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
			toast.success("Organisation saved.")
			if (values.slug !== slug) {
				await navigate({
					to: "/$orgSlug/settings",
					params: { orgSlug: values.slug },
					search: { section: "general" },
					replace: true,
				})
			}
		},
	})

	return (
		<SettingsSection title="General">
			<form
				noValidate
				className="max-w-md"
				onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
			>
				<FieldGroup>
					<Field data-invalid={!!errors.name}>
						<FieldLabel htmlFor="org-name">Name</FieldLabel>
						<Input
							id="org-name"
							autoComplete="off"
							disabled={!canEdit}
							aria-invalid={!!errors.name}
							{...form.register("name")}
						/>
						<FieldError errors={[errors.name]} />
					</Field>
					<Field data-invalid={!!errors.slug}>
						<FieldLabel htmlFor="org-slug">Slug</FieldLabel>
						<Input
							id="org-slug"
							autoComplete="off"
							disabled={!canEdit}
							aria-invalid={!!errors.slug}
							{...form.register("slug")}
						/>
						<FieldDescription>
							Used in your organisation's address. Changing it changes every
							link.
						</FieldDescription>
						<FieldError errors={[errors.slug]} />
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
