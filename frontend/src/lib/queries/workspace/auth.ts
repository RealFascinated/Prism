import { queryOptions } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { toApiError } from "@/lib/http/api-error"
import { requireData } from "@/lib/http/api-request"
import { toCurrentUser } from "@/lib/project/entities"
import { queryKeys } from "@/lib/queries/keys"

export const setupStatusQuery = queryOptions({
	queryKey: queryKeys.setupStatus(),
	queryFn: async () =>
		requireData(await api.GET("/api/v1/setup/status")).setupRequired,
	staleTime: 0,
})

/**
 * Display and redirect data only (the server authorises every request itself), so
 * navigations reuse it for a minute. A session revoked elsewhere can look signed in
 * for up to this long, until the next API call answers 401. Every flow that changes
 * who is signed in clears the cache or sets this key.
 */
const currentUserFreshMs = 60_000

export const currentUserQuery = queryOptions({
	queryKey: queryKeys.currentUser(),
	queryFn: async () => {
		const { data, error, response } = await api.GET("/api/v1/auth/me")
		if (data) {
			return toCurrentUser(data)
		}
		if (response.status === 401) {
			return null
		}
		throw toApiError(error, response)
	},
	staleTime: currentUserFreshMs,
})

export const twoFactorStatusQuery = queryOptions({
	queryKey: queryKeys.twoFactor(),
	queryFn: async () => {
		const status = requireData(await api.GET("/api/v1/auth/2fa"))
		return {
			enabled: status.enabled,
			recoveryCodesRemaining: status.recoveryCodesRemaining,
		}
	},
	staleTime: 0,
})
