import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation } from "@tanstack/react-query"
import { useId, type ReactNode } from "react"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { FormMessage } from "@/components/form-message"
import { Button } from "@/components/ui/button"
import {
	Dialog,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog"
import {
	Field,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field"
import { Input } from "@/components/ui/input"
import { errorMessage } from "@/lib/api-error"
import { nameSchema, slugSchema, slugify } from "@/lib/slug"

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
		<Dialog
			open={open}
			onOpenChange={(next) => {
				if (!next) {
					form.reset()
					mutation.reset()
				}
				onOpenChange(next)
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					<DialogDescription>{description}</DialogDescription>
				</DialogHeader>
				<form
					noValidate
					onSubmit={form.handleSubmit((values) => mutation.mutate(values))}
				>
					<FieldGroup>
						<Field data-invalid={!!errors.name}>
							<FieldLabel htmlFor={`${formId}-name`}>Name</FieldLabel>
							<Input
								id={`${formId}-name`}
								autoComplete="off"
								aria-invalid={!!errors.name}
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
							<FieldError errors={[errors.name]} />
						</Field>
						<Field data-invalid={!!errors.slug}>
							<FieldLabel htmlFor={`${formId}-slug`}>Slug</FieldLabel>
							<Input
								id={`${formId}-slug`}
								autoComplete="off"
								aria-invalid={!!errors.slug}
								{...form.register("slug")}
							/>
							<FieldError errors={[errors.slug]} />
						</Field>
						{extraFields}
						{mutation.error && (
							<FormMessage message={errorMessage(mutation.error)} />
						)}
					</FieldGroup>
					<DialogFooter className="mt-4">
						<Button
							type="submit"
							disabled={mutation.isPending || submitDisabled}
						>
							{mutation.isPending ? "Creating…" : submitLabel}
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	)
}
