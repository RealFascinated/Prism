import { zodResolver } from "@hookform/resolvers/zod"
import { useMutation } from "@tanstack/react-query"
import { useForm } from "react-hook-form"
import { z } from "zod"
import { FormDialog } from "@/components/shared/form-dialog"
import { TextField } from "@/components/shared/text-field"
import { nameSchema } from "@/lib/format/slug"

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
			pendingLabel="Saving…"
		>
			<TextField
				id="dashboard-name"
				label="Name"
				error={errors.name}
				autoComplete="off"
				{...form.register("name")}
			/>
		</FormDialog>
	)
}
