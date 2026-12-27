import { useMutation, useQueryClient } from "@tanstack/react-query"
import { useRef, useState } from "react"
import { toast } from "sonner"
import { FormMessage } from "@/components/shared/form-message"
import { ProjectIcon } from "@/components/project/project-icon"
import { Button } from "@/components/ui/button"
import { errorMessage } from "@/lib/http/api-error"
import type { Project } from "@/lib/project/entities"
import {
	ICON_TYPES,
	iconFileProblem,
	removeProjectIcon,
	uploadProjectIcon,
} from "@/lib/project/project-icon"
import { queryKeys } from "@/lib/queries/keys"

type IconFieldProps = {
	project: Pick<Project, "id" | "name" | "iconUpdatedAt">
	canEdit: boolean
}

export function IconField({ project, canEdit }: IconFieldProps) {
	const queryClient = useQueryClient()
	const fileInput = useRef<HTMLInputElement>(null)
	const [problem, setProblem] = useState<string>()

	const refresh = () =>
		queryClient.invalidateQueries({ queryKey: queryKeys.orgs() })
	const upload = useMutation({
		mutationFn: (file: File) => uploadProjectIcon(project.id, file),
		onSuccess: async () => {
			await refresh()
			toast.success("Icon updated.")
		},
		onError: (error) => setProblem(errorMessage(error)),
	})
	const remove = useMutation({
		mutationFn: () => removeProjectIcon(project.id),
		onSuccess: async () => {
			await refresh()
			toast.success("Icon removed.")
		},
		onError: (error) => setProblem(errorMessage(error)),
	})
	const busy = upload.isPending || remove.isPending

	return (
		<div className="flex flex-col gap-2">
			<span className="text-sm font-medium">Icon</span>
			<div className="flex items-center gap-4">
				<ProjectIcon project={project} size="lg" />
				<div className="flex flex-col gap-2">
					<div className="flex gap-2">
						<Button
							type="button"
							variant="outline"
							disabled={!canEdit || busy}
							onClick={() => fileInput.current?.click()}
						>
							{upload.isPending ? "Uploading…" : "Upload"}
						</Button>
						{project.iconUpdatedAt && (
							<Button
								type="button"
								variant="outline"
								disabled={!canEdit || busy}
								onClick={() => {
									setProblem(undefined)
									remove.mutate()
								}}
							>
								Remove
							</Button>
						)}
					</div>
					<p className="text-muted-foreground">
						PNG, JPEG or WebP, up to 5 MiB.
					</p>
				</div>
				<input
					ref={fileInput}
					type="file"
					accept={ICON_TYPES.join(",")}
					className="hidden"
					onChange={(event) => {
						const file = event.target.files?.[0]
						event.target.value = ""
						if (!file) {
							return
						}
						const fileProblem = iconFileProblem(file)
						setProblem(fileProblem)
						if (!fileProblem) {
							upload.mutate(file)
						}
					}}
				/>
			</div>
			{problem && <FormMessage message={problem} />}
		</div>
	)
}
