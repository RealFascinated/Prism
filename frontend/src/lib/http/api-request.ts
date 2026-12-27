import { toApiError } from "@/lib/http/api-error"

export function requireOk(result: { error?: unknown; response: Response }) {
	if (!result.response.ok) {
		throw toApiError(result.error, result.response)
	}
}

export function requireData<T>(result: {
	data?: T
	error?: unknown
	response: Response
}): T {
	if (result.data === undefined) {
		throw toApiError(result.error, result.response)
	}
	return result.data
}
