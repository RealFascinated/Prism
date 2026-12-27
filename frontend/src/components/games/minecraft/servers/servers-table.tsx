import { Link, useNavigate, useParams } from "@tanstack/react-router"
import type { ReactNode } from "react"
import { ResponsiveTable } from "@/components/shared/responsive-table"
import type { ResponsiveColumn } from "@/lib/responsive-table"
import { Timestamp } from "@/components/shared/timestamp"
import {
	proxyLinkText,
	softwareLabel,
	type ServerRow,
} from "@/lib/queries/servers/server-analytics"
import type { GamePageSearch } from "@/lib/queries/games/game-page"
import {
	figure,
	panelTableClassName,
} from "@/components/games/minecraft/page-kit"
import {
	serverRowLabel,
	shortId,
} from "@/components/games/minecraft/servers/server-labels"
import { ServerStatusBadge } from "@/components/games/minecraft/servers/server-status-badge"

export const entityNameLinkClassName = "underline underline-offset-4"

/**
 * The servers table on the Servers page. A row opens its server unless the server is deleted; the row
 * menu comes from `renderAction`, which is left out for viewers who cannot change servers.
 *
 * @param props the rows, their online counts and tick values, the page range and the optional row action
 */
export function ServersTable({
	rows,
	onlineByServer,
	locale,
	search,
	renderAction,
}: {
	rows: readonly ServerRow[]
	onlineByServer: ReadonlyMap<string, number | null>
	locale: string
	search: GamePageSearch
	renderAction?: (row: ServerRow) => ReactNode
}) {
	const navigate = useNavigate()
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const { from, to, refresh, compare } = search
	const nameCounts = new Map<string, number>()
	for (const row of rows) {
		const name = serverRowLabel(row).name
		nameCounts.set(name, (nameCounts.get(name) ?? 0) + 1)
	}
	const destinationOf = (row: ServerRow) => ({
		to: "/$orgSlug/$projectSlug/servers/$serverId" as const,
		params: { orgSlug, projectSlug, serverId: row.id },
		search: { from, to, refresh, compare },
	})

	const columns: ResponsiveColumn<ServerRow>[] = [
		{
			key: "server",
			header: "Server",
			primary: true,
			cell: (row) => {
				const name = serverRowLabel(row).name
				return (
					<>
						<div className="font-medium">
							{row.status === "deleted" ? (
								name
							) : (
								<Link
									className={entityNameLinkClassName}
									{...destinationOf(row)}
									onClick={(event) => event.stopPropagation()}
								>
									{name}
								</Link>
							)}
						</div>
						{(nameCounts.get(name) ?? 0) > 1 && (
							<div className="text-xs text-muted-foreground">
								{shortId(row.id)}
							</div>
						)}
					</>
				)
			},
		},
		{
			key: "software",
			header: "Software",
			cell: (row) => softwareLabel(row.software),
		},
		{
			key: "status",
			header: "Status",
			cell: (row) => <ServerStatusBadge status={row.status} />,
		},
		{
			key: "proxy",
			header: "Proxy",
			cell: (row) => proxyLinkText(row.proxyLink),
		},
		{
			key: "lastSeen",
			header: "Last seen",
			cell: (row) =>
				row.server.last_seen ? <Timestamp value={row.server.last_seen} /> : "–",
		},
		{
			key: "online",
			header: "Online now",
			align: "right",
			className: "tabular-nums",
			cell: (row) =>
				figure(onlineByServer.get(row.id) ?? null, "number", 0, locale),
		},
		{
			key: "tps",
			header: "TPS",
			align: "right",
			className: "tabular-nums",
			cell: (row) => figure(row.tickValue, "number", 1, locale),
		},
		{
			key: "mspt",
			header: "Average MSPT",
			align: "right",
			className: "tabular-nums",
			cell: (row) =>
				row.tickMetric === undefined
					? "–"
					: figure(row.msptValue, "number", 1, locale),
		},
	]

	const actionProps = renderAction
		? {
				actions: (row: ServerRow) =>
					row.status === "deleted" ? null : renderAction(row),
				actionsLabel: (row: ServerRow) =>
					`Actions for ${serverRowLabel(row).name}`,
			}
		: {}

	return (
		<ResponsiveTable
			embedded
			tableClassName={panelTableClassName}
			caption="Registered servers with online players and tick health"
			rows={rows}
			columns={columns}
			rowKey={(row) => row.id}
			onRowClick={(row) =>
				row.status === "deleted"
					? undefined
					: () => void navigate(destinationOf(row))
			}
			{...actionProps}
		/>
	)
}
