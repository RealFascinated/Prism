import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation } from "@tanstack/react-query"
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
import { nameSchema } from "@/lib/slug"

const schema = z.object({
	name: nameSchema,
})
type Values = z.infer<typeof schema>

type DashboardFormDialogProps = {
	open: boolean
	onOpenChange: (open: boolean) => void
	title: string
	description: string
	submitLabel: string
	initialValues?: Values
	onSubmit: (values: Values) => Promise<unknown>
}

/** Name form shared by create and rename; errors such as a taken name show inside the dialog. */
export function DashboardFormDialog({
	open,
	onOpenChange,
	title,
	description,
	submitLabel,
	initialValues = { name: "" },
	onSubmit,
}: DashboardFormDialogProps) {
	const form = useForm<Values>({
		resolver: zodResolver(schema),
		values: initialValues,
	})
	const mutation = useMutation({
		mutationFn: onSubmit,
		onSuccess: () => {
			form.reset()
			onOpenChange(false)
		},
	})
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
							<FieldLabel htmlFor="dashboard-name">Name</FieldLabel>
							<Input
								id="dashboard-name"
								autoComplete="off"
								aria-invalid={!!errors.name}
								{...form.register("name")}
							/>
							<FieldError errors={[errors.name]} />
						</Field>
						{mutation.error && (
							<FormMessage message={errorMessage(mutation.error)} />
						)}
					</FieldGroup>
					<DialogFooter className="mt-4">
						<Button type="submit" disabled={mutation.isPending}>
							{mutation.isPending ? "Saving…" : submitLabel}
						</Button>
					</DialogFooter>
				</form>
			</DialogContent>
		</Dialog>
	)
}
