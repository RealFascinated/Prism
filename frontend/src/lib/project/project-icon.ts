import { api } from "@/lib/http/api"
import { requireOk } from "@/lib/http/api-request"

const ICON_MAX_BYTES = 5 * 1024 * 1024
export const ICON_TYPES = ["image/png", "image/jpeg", "image/webp"]

/** Returns a plain-words problem with the file, or undefined when it can be uploaded. */
export function iconFileProblem(file: File): string | undefined {
	if (!ICON_TYPES.includes(file.type)) {
		return "Use a PNG, JPEG or WebP image."
	}
	if (file.size > ICON_MAX_BYTES) {
		return "The image is too large. Use one up to 5 MiB."
	}
	return undefined
}

export async function uploadProjectIcon(projectId: string, file: File) {
	const result = await api.PUT("/api/v1/projects/{projectId}/icon", {
		params: { path: { projectId } },
		body: { file: file as unknown as string },
		bodySerializer: () => {
			const formData = new FormData()
			formData.append("file", file)
			return formData
		},
	})
	requireOk(result)
}

export async function removeProjectIcon(projectId: string) {
	const result = await api.DELETE("/api/v1/projects/{projectId}/icon", {
		params: { path: { projectId } },
	})
	requireOk(result)
}
