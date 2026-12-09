import { queryOptions } from "@tanstack/react-query"
import { api } from "../api"
import { toApiError } from "../api-error"
import { requireData } from "../api-request"
import { toCurrentUser } from "../entities"
import { queryKeys } from "./keys"

export const setupStatusQuery = queryOptions({
	queryKey: queryKeys.setupStatus(),
	queryFn: async () =>
		requireData(await api.GET("/api/v1/setup/status")).setupRequired === true,
	staleTime: 0,
})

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
	staleTime: 0,
})

export const twoFactorStatusQuery = queryOptions({
	queryKey: queryKeys.twoFactor(),
	queryFn: async () => {
		const status = requireData(await api.GET("/api/v1/auth/2fa"))
		return {
			enabled: status.enabled === true,
			recoveryCodesRemaining: status.recoveryCodesRemaining ?? 0,
		}
	},
	staleTime: 0,
})
