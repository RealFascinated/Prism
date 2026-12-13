import { useMutation } from "@tanstack/react-query"
import { api } from "@/lib/api"
import { requireOk } from "@/lib/api-request"

export function useResendVerification() {
	return useMutation({
		mutationFn: async (email: string) => {
			requireOk(
				await api.POST("/api/v1/auth/resend-verification", {
					body: { email },
				})
			)
		},
	})
}
