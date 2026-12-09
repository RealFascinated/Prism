import { useQuery } from "@tanstack/react-query"
import { Hint } from "@/components/hint"
import { StarIcon } from "lucide-react"
import { Button } from "@/components/ui/button"
import { dashboardQuery } from "@/lib/queries/dashboards"
import { useStarDashboard } from "@/lib/use-dashboard-actions"
import { cn } from "cn"

type DashboardStarButtonProps = {
	projectId: string
	dashboardId: string
}

/** Icon-only star toggle for a dashboard, shown next to its name in the app header. */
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
