import { Link, useNavigate, useParams } from "@tanstack/react-router"
import { ChevronRight } from "lucide-react"
import { Fragment, type ReactNode } from "react"
import { Timestamp } from "@/components/timestamp"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import {
	proxyLinkText,
	serverStatusLabels,
	softwareLabel,
	type ServerRow,
} from "@/lib/queries/server-analytics"
import { figure, panelTableClassName } from "./page-kit"
import { serverRowLabel } from "./server-labels"

export function ServersTable({
	rows,
	onlineByServer,
	locale,
	renderAction,
}: {
	rows: readonly ServerRow[]
	onlineByServer: ReadonlyMap<string, number | null>
	locale: string
	renderAction?: (row: ServerRow) => ReactNode
}) {
	const navigate = useNavigate()
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const nameCounts = new Map<string, number>()
	for (const row of rows) {
		const name = serverRowLabel(row).name
		nameCounts.set(name, (nameCounts.get(name) ?? 0) + 1)
	}
	return (
		<Table className={panelTableClassName}>
			<caption className="sr-only">
				Registered servers with online players and tick health
			</caption>
			<TableHeader>
				<TableRow>
					<TableHead>Server</TableHead>
					<TableHead>Software</TableHead>
					<TableHead>Status</TableHead>
					<TableHead>Proxy</TableHead>
					<TableHead>Last seen</TableHead>
					<TableHead className="text-right">Online now</TableHead>
					<TableHead className="text-right">TPS</TableHead>
					<TableHead className="text-right">Average MSPT</TableHead>
					<TableHead className="w-0 text-right">
						<span className="sr-only">View</span>
					</TableHead>
					{renderAction && (
						<TableHead>
							<span className="sr-only">Actions</span>
						</TableHead>
					)}
				</TableRow>
			</TableHeader>
			<TableBody>
				{rows.map((row, index) => {
					const name = serverRowLabel(row).name
					const canOpen = row.status !== "deleted"
					const destination = {
						to: "/$orgSlug/$projectSlug/servers/$serverId" as const,
						params: { orgSlug, projectSlug, serverId: row.id },
					}
					return (
						<Fragment key={row.id}>
							{row.status === "deleted" &&
								rows[index - 1]?.status !== "deleted" && (
									<TableRow>
										<TableCell
											colSpan={renderAction ? 10 : 9}
											className="text-xs font-medium text-muted-foreground"
										>
											Deleted
										</TableCell>
									</TableRow>
								)}
							<TableRow
								className={canOpen ? "cursor-pointer" : undefined}
								onClick={() => {
									if (canOpen) {
										void navigate(destination)
									}
								}}
							>
								<TableCell>
									<div className="font-medium">
										{canOpen ? (
											<Link
												className="underline-offset-4 hover:underline"
												{...destination}
												onClick={(event) => event.stopPropagation()}
											>
												{name}
											</Link>
										) : (
											name
										)}
									</div>
									{(nameCounts.get(name) ?? 0) > 1 && (
										<div className="text-xs text-muted-foreground">
											{row.id.slice(-8)}
										</div>
									)}
								</TableCell>
								<TableCell>{softwareLabel(row.software)}</TableCell>
								<TableCell>{serverStatusLabels[row.status]}</TableCell>
								<TableCell>{proxyLinkText(row.proxyLink)}</TableCell>
								<TableCell className="whitespace-nowrap">
									{row.server.last_seen ? (
										<Timestamp value={row.server.last_seen} />
									) : (
										"–"
									)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(
										onlineByServer.get(row.id) ?? null,
										"number",
										0,
										locale
									)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.tickValue, "number", 1, locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{row.tickMetric === undefined
										? "–"
										: figure(row.msptValue, "number", 1, locale)}
								</TableCell>
								<TableCell className="w-0 text-right whitespace-nowrap">
									{canOpen ? (
										<Link
											className="inline-flex items-center gap-0.5 text-sm font-medium text-muted-foreground underline-offset-4 hover:text-foreground hover:underline"
											{...destination}
											onClick={(event) => event.stopPropagation()}
											aria-label={`View ${name}`}
										>
											View
											<ChevronRight className="size-4" aria-hidden="true" />
										</Link>
									) : (
										"–"
									)}
								</TableCell>
								{renderAction && (
									<TableCell className="w-0 text-right">
										{row.status !== "deleted" && renderAction(row)}
									</TableCell>
								)}
							</TableRow>
						</Fragment>
					)
				})}
			</TableBody>
		</Table>
	)
}
