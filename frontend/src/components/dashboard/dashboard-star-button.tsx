import { useQuery } from "@tanstack/react-query"
import { Hint } from "@/components/shared/hint"
import { StarIcon } from "lucide-react"
import { Button } from "@/components/ui/button"
import { dashboardQuery } from "@/lib/queries/dashboard/dashboards"
import { useStarDashboard } from "@/lib/dashboard/use-dashboard-actions"
import { cn } from "cn"

type DashboardStarButtonProps = {
	projectId: string
	dashboardId: string
}

export function DashboardStarButton({
	projectId,
	dashboardId,
}: DashboardStarButtonProps) {
	const dashboard = useQuery(dashboardQuery(projectId, dashboardId))
	const star = useStarDashboard(projectId)
	if (!dashboard.data) {
		return null
	}
	const starred = !!dashboard.data.starred
	const label = starred ? "Unstar dashboard" : "Star dashboard"

	return (
		<Hint content={label}>
			<Button
				variant="ghost"
				size="icon-sm"
				aria-label={label}
				aria-pressed={starred}
				disabled={star.isPending}
				onClick={() => star.mutate({ dashboardId, starred: !starred })}
			>
				<StarIcon className={cn(starred && "fill-primary text-primary")} />
			</Button>
		</Hint>
	)
}
