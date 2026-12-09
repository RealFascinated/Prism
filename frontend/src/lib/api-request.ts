import { toApiError } from "./api-error"

/** Throws an ApiError unless the response is a success, for endpoints that return no body. */
export function requireOk(result: { error?: unknown; response: Response }) {
	if (!result.response.ok) {
		throw toApiError(result.error, result.response)
	}
}

/** The response body of a successful call; throws an ApiError when the call failed. */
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
