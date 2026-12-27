import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation } from "@tanstack/react-query"
import { useId, type ReactNode } from "react"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { FormDialog } from "@/components/shared/form-dialog"
import { TextField } from "@/components/shared/text-field"
import { nameSchema, slugSchema, slugify } from "@/lib/format/slug"

const schema = z.object({ name: nameSchema, slug: slugSchema })
type Values = z.infer<typeof schema>

type CreateNamedDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	title: string
	description: string
	submitLabel: string
	/** Sends the create request; throws an ApiError when it fails. */
	create: (values: Values) => Promise<{ slug: string }>
	onCreated: (created: { slug: string }) => void
	/** Fields rendered after name and slug, inside the same form. */
	extraFields?: ReactNode
	/** Blocks submission, for example while a field the create needs cannot load. */
	submitDisabled?: boolean
}

/** The slug follows the name until the user edits it. */
export function CreateNamedDialog({
	open,
	onOpenChange,
	title,
	description,
	submitLabel,
	create,
	onCreated,
	extraFields,
	submitDisabled = false,
}: CreateNamedDialogProps) {
	const formId = useId()
	const form = useForm<Values>({
		resolver: zodResolver(schema),
		defaultValues: { name: "", slug: "" },
	})

	const mutation = useMutation({
		mutationFn: create,
		onSuccess: (created) => {
			form.reset()
			onOpenChange(false)
			onCreated(created)
		},
	})

	const nameField = form.register("name")
	const { errors } = form.formState

	return (
		<FormDialog
			open={open}
			onOpenChange={onOpenChange}
			onClose={() => {
				form.reset()
				mutation.reset()
			}}
			title={title}
			description={description}
			onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
			error={mutation.error}
			pending={mutation.isPending}
			submitLabel={submitLabel}
			pendingLabel="Creating…"
			submitDisabled={submitDisabled}
		>
			<TextField
				id={`${formId}-name`}
				label="Name"
				error={errors.name}
				autoComplete="off"
				{...nameField}
				onChange={(event) => {
					void nameField.onChange(event)
					if (!form.getFieldState("slug").isDirty) {
						form.setValue("slug", slugify(event.target.value), {
							shouldValidate: form.formState.isSubmitted,
						})
					}
				}}
			/>
			<TextField
				id={`${formId}-slug`}
				label="Slug"
				error={errors.slug}
				autoComplete="off"
				{...form.register("slug")}
			/>
			{extraFields}
		</FormDialog>
	)
}
