import { StatusBadge, type StatusTone } from "@/components/shared/status-badge"
import {
	type ServerStatus,
	serverStatusLabels,
} from "@/lib/queries/servers/server-analytics"

const statusTones: Record<ServerStatus, StatusTone> = {
	reporting: "success",
	stale: "warning",
	archived: "neutral",
	deleted: "neutral",
}

export function ServerStatusBadge({ status }: { status: ServerStatus }) {
	return (
		<StatusBadge tone={statusTones[status]}>
			{serverStatusLabels[status]}
		</StatusBadge>
	)
}
