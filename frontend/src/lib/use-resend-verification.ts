import { useMutation } from "@tanstack/react-query"
import { api } from "@/lib/api"
import { toApiError } from "@/lib/api-error"

export function useResendVerification() {
	return useMutation({
		mutationFn: async (email: string) => {
			const { error, response } = await api.POST(
				"/api/v1/auth/resend-verification",
				{ body: { email } }
			)
			if (!response.ok) {
				throw toApiError(error, response)
			}
		},
	})
}
