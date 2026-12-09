import { useMutation, useQueryClient } from "@tanstack/react-query"
import { toast } from "sonner"
import { errorMessage } from "./api-error"
import { setDashboardStar } from "./dashboards"
import { queryKeys } from "./queries/keys"

/** Optimistic-free star toggle: refreshes the list and the open dashboard afterwards. */
export function useStarDashboard(projectId: string) {
	const queryClient = useQueryClient()
	return useMutation({
		mutationFn: (input: { dashboardId: string; starred: boolean }) =>
			setDashboardStar(projectId, input.dashboardId, input.starred),
		onSuccess: () =>
			queryClient.invalidateQueries({
				queryKey: queryKeys.dashboards(projectId),
			}),
		onError: (error) => toast.error(errorMessage(error)),
	})
}
