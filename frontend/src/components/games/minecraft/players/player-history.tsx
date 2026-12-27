import { Fragment, useState, type ReactNode } from "react"
import { ChevronRight } from "lucide-react"
import { Button } from "@/components/ui/button"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import { Timestamp } from "@/components/shared/timestamp"
import { formatDateTime } from "@/lib/format/format"
import { humanize } from "@/lib/panels/display"
import type {
	PlayerActivity,
	PlayerVisit,
} from "@/lib/queries/players/actor-profile"
import { serverBreakdown } from "@/lib/queries/players/profile-activity"
import {
	figure,
	ListPanel,
	PanelGrid,
	TablePanel,
	panelTableClassName,
} from "@/components/games/minecraft/page-kit"

const pageSize = 10
const reasons: Record<string, string> = {
	quit: "Quit",
	gap: "Connection lost",
	pending: "Awaiting reconnect",
	open: "Open",
	next_join: "Rejoined",
	continued: "Continued past range",
	idle: "Idle",
}

function HistoryTable({
	headings,
	numericHeadings = [],
	children,
	empty,
}: {
	headings: string[]
	numericHeadings?: string[]
	children: ReactNode
	empty?: string
}) {
	if (empty) {
		return <p className="px-4 pb-4 text-sm text-muted-foreground">{empty}</p>
	}
	return (
		<Table className={panelTableClassName}>
			<TableHeader>
				<TableRow>
					{headings.map((heading) => (
						<TableHead
							key={heading}
							scope="col"
							className={
								numericHeadings.includes(heading) ? "text-right" : undefined
							}
						>
							{heading}
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>{children}</TableBody>
		</Table>
	)
}

export function deathCauseLabel(cause: string) {
	return humanize(cause.replace(/^minecraft:/, ""))
}

export function PlayerHistory({
	activity,
	servers,
	locale,
	grid,
}: {
	activity: PlayerActivity
	servers: Record<string, string>
	locale: string
	grid: ReactNode
}) {
	const [page, setPage] = useState(0)
	const [expanded, setExpanded] = useState<string>()
	const { sessions, visits, events } = activity
	const pages = Math.ceil(sessions.length / pageSize)
	const index = Math.max(0, Math.min(page, pages - 1))
	const visible = sessions.slice(index * pageSize, (index + 1) * pageSize)
	const breakdown = serverBreakdown(visits)
	const duration = (value?: number | null) =>
		figure(value ?? null, "duration_ms", 0, locale)
	const serverName = (id?: string) =>
		id ? (servers[id] ?? "Unknown server") : "–"
	const visitName = (visit: PlayerVisit) => serverName(visit.server)
	return (
		<>
			<PanelGrid columns={2}>
				<ListPanel title="Connected time by weekday and hour (UTC)">
					<div className="min-h-56 flex-1">{grid}</div>
				</ListPanel>
				<TablePanel title="Servers">
					<HistoryTable
						headings={["Server", "Visits", "Connected", "Active", "Last visit"]}
						numericHeadings={["Visits", "Connected", "Active"]}
						empty={
							!breakdown.length ? "No server visits in this range." : undefined
						}
					>
						{breakdown.map((row) => (
							<TableRow key={row.server}>
								<TableCell>{serverName(row.server)}</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.count, "number", 0, locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{duration(row.connected)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{duration(row.active)}
								</TableCell>
								<TableCell>
									<Timestamp value={row.last} />
								</TableCell>
							</TableRow>
						))}
					</HistoryTable>
				</TablePanel>
			</PanelGrid>
			<TablePanel
				title="Session history"
				action={
					pages > 1 && (
						<div className="flex items-center gap-2 text-xs text-muted-foreground">
							<Button
								variant="outline"
								size="xs"
								disabled={!index}
								onClick={() => setPage(index - 1)}
							>
								Previous
							</Button>
							{index + 1} / {pages}
							<Button
								variant="outline"
								size="xs"
								disabled={index + 1 >= pages}
								onClick={() => setPage(index + 1)}
							>
								Next
							</Button>
						</div>
					)
				}
			>
				<HistoryTable
					headings={[
						"Start in range",
						"Last seen",
						"Connected",
						"Active",
						"Servers",
						"End reason",
					]}
					numericHeadings={["Connected", "Active"]}
					empty={!sessions.length ? "No sessions in this range." : undefined}
				>
					{visible.map((session) => {
						const start = Date.parse(session.started_at)
						const end = Date.parse(session.ended_at)
						const stops = visits
							.filter(
								(visit) =>
									Date.parse(visit.started_at) < end &&
									Date.parse(visit.ended_at) > start
							)
							.reverse()
						const path = stops.map(visitName).join(" → ")
						const isExpanded = expanded === session.started_at
						const label = formatDateTime(start, locale)
						return (
							<Fragment key={session.started_at}>
								<TableRow>
									<TableCell>
										{stops.length ? (
											<button
												type="button"
												className="inline-flex items-center gap-1 font-medium hover:underline"
												aria-expanded={isExpanded}
												onClick={() =>
													setExpanded(
														isExpanded ? undefined : session.started_at
													)
												}
											>
												<ChevronRight
													aria-hidden
													className={isExpanded ? "size-4 rotate-90" : "size-4"}
												/>
												{label}
											</button>
										) : (
											label
										)}
									</TableCell>
									<TableCell>{formatDateTime(end, locale)}</TableCell>
									<TableCell className="text-right tabular-nums">
										{duration(session.connected_ms)}
									</TableCell>
									<TableCell className="text-right tabular-nums">
										{duration(session.active_ms)}
									</TableCell>
									<TableCell className="max-w-64 truncate" title={path}>
										{path || "–"}
									</TableCell>
									<TableCell>
										{reasons[session.reason] ?? humanize(session.reason)}
										{session.estimated ? " · Estimated" : ""}
										{session.incomplete ? " · Partial" : ""}
									</TableCell>
								</TableRow>
								{isExpanded && stops.length > 0 && (
									<TableRow>
										<TableCell colSpan={6} className="bg-muted/30">
											<ol className="grid gap-2 px-4 py-2">
												{stops.map((visit) => (
													<li
														key={visit.server + visit.started_at}
														className="flex flex-wrap gap-x-4 text-xs text-muted-foreground"
													>
														<span>
															{formatDateTime(visit.started_at, locale)}
														</span>
														<span className="font-medium text-foreground">
															{visitName(visit)}
														</span>
														<span>
															{duration(visit.connected_ms)} connected
														</span>
														{visit.active_ms != null && (
															<span>{duration(visit.active_ms)} active</span>
														)}
													</li>
												))}
											</ol>
										</TableCell>
									</TableRow>
								)}
							</Fragment>
						)
					})}
				</HistoryTable>
			</TablePanel>
			<TablePanel title="Recent events">
				<HistoryTable
					headings={["Time", "Event", "Server", "Details"]}
					empty={!events.length ? "No events in this range." : undefined}
				>
					{events.map((event, position) => {
						const detail =
							event.name === "player.death" && event.detail
								? event.detail.replace(/^[^·]+?(?= · |$)/, deathCauseLabel)
								: event.detail
						return (
							<TableRow key={position}>
								<TableCell>{formatDateTime(event.timestamp, locale)}</TableCell>
								<TableCell>{humanize(event.name)}</TableCell>
								<TableCell>{serverName(event.server)}</TableCell>
								<TableCell className="max-w-72 truncate" title={detail}>
									{detail ?? "–"}
								</TableCell>
							</TableRow>
						)
					})}
				</HistoryTable>
			</TablePanel>
		</>
	)
}
