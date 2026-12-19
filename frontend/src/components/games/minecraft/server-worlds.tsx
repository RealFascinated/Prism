import { useQueries, useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import type { FormatId } from "@/lib/formats"
import {
	serverAnalyticsQuery,
	serverGauge,
	serverGaugeTemplate,
	tableRows,
} from "@/lib/queries/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers"
import type { TimeRange } from "@/lib/time-range"
import { ChartPanel, PanelGrid, SectionHeading, figure } from "./page-kit"

/** The props of the worlds card: the server and the range its latest readings are taken over. */
export type ServerWorldsProps = {
	projectId: string
	server: MinecraftServer
	serverId: string
	range: TimeRange
	refetchInterval: number | false
	locale: string
}

/** The per-world gauges, each charted on its own scale. */
const worldGauges = [
	{
		key: "chunks",
		label: "Loaded chunks",
		metric: serverGauge.worldChunks,
		format: "number",
		decimals: 0,
	},
	{
		key: "entities",
		label: "Entities",
		metric: serverGauge.worldEntities,
		format: "number",
		decimals: 0,
	},
	{
		key: "size",
		label: "Disk size",
		metric: serverGauge.worldSizeBytes,
		format: "bytes",
		decimals: 1,
	},
] as const

type BarRow = {
	key: string
	label: string
	value: number | null
}

/**
 * Horizontal bars for one metric, with every row's name and formatted value always visible.
 * Bars scale against the largest positive value; an unknown value shows no bar and a dash.
 *
 * @param props.rows the rows to chart
 * @param props.label the chart's name for screen readers
 * @param props.format the format the values use
 * @param props.decimals the decimals the values show
 * @param props.locale the page locale
 */
function HorizontalBars({
	rows,
	label,
	format,
	decimals,
	locale,
}: {
	rows: BarRow[]
	label: string
	format: FormatId
	decimals: number
	locale: string
}) {
	const largest = Math.max(
		1,
		...rows.map((row) => (row.value !== null && row.value > 0 ? row.value : 0))
	)
	return (
		<ul aria-label={label} className="flex flex-col gap-1">
			{rows.map((row) => {
				const ratio =
					row.value !== null && row.value > 0 ? row.value / largest : 0
				return (
					<li
						key={row.key}
						className="grid grid-cols-[minmax(0,7rem)_minmax(0,1fr)_auto] items-center gap-2 text-xs sm:grid-cols-[minmax(0,10rem)_minmax(0,1fr)_auto]"
					>
						<span className="min-w-0 leading-tight break-words">
							{row.label}
						</span>
						<div
							aria-hidden="true"
							className="flex h-2 min-w-0 items-center overflow-hidden rounded-full bg-muted"
						>
							<div
								className="h-full rounded-full bg-primary/70"
								style={{ width: `${ratio * 100}%` }}
							/>
						</div>
						<span className="w-20 shrink-0 text-right tabular-nums">
							{figure(row.value, format, decimals, locale)}
						</span>
					</li>
				)
			})}
		</ul>
	)
}

/**
 * The per-world and per-mob charts: each world's latest chunks, entities and size on separate
 * scales, and the latest count of each mob type as labelled horizontal bars. Each world is keyed
 * by its name, so two worlds never merge.
 *
 * @param props the server, its range and refresh interval
 */
export function ServerWorlds(props: ServerWorldsProps) {
	const worldQueries = useQueries({
		queries: worldGauges.map((gauge) => ({
			...serverAnalyticsQuery(
				props.projectId,
				serverGaugeTemplate(props.serverId, gauge.metric, "latest", ["world"]),
				props.range
			),
			refetchInterval: props.refetchInterval,
		})),
	})
	const mobQuery = useQuery({
		...serverAnalyticsQuery(
			props.projectId,
			serverGaugeTemplate(props.serverId, serverGauge.mobs, "latest", ["type"]),
			props.range
		),
		refetchInterval: props.refetchInterval,
	})
	const worlds = new Map<string, Record<string, number | null>>()
	worldQueries.forEach((query, index) => {
		for (const row of query.data ? tableRows(query.data) : []) {
			const world = String(row.keys[0] ?? "")
			const figures = worlds.get(world) ?? {}
			figures[worldGauges[index].key] = row.value
			worlds.set(world, figures)
		}
	})
	const mobs = [...(mobQuery.data ? tableRows(mobQuery.data) : [])].sort(
		(left, right) => (right.value ?? 0) - (left.value ?? 0)
	)
	const mobRows: BarRow[] = mobs.map((row) => {
		const type = String(row.keys[0] ?? "")
		return { key: type, label: type, value: row.value }
	})
	const error =
		worldQueries.find((query) => query.error)?.error ?? mobQuery.error
	const pending =
		worldQueries.some((query) => query.isPending) || mobQuery.isPending
	const state = {
		pending,
		error,
		onRetry: () => {
			worldQueries.forEach((query) => void query.refetch())
			void mobQuery.refetch()
		},
	}
	return (
		<>
			<SectionHeading title="Worlds" />
			<PanelGrid columns={2}>
				<ChartPanel title="Worlds" size="main" className="h-full">
					<GameQueryState
						{...state}
						layout="chart"
						empty={worlds.size === 0}
						emptyMessage="No world data in this range."
					>
						<div
							role="region"
							aria-label="Worlds by metric"
							tabIndex={0}
							className="flex h-full min-h-0 flex-col gap-3 overflow-y-auto pr-1 focus-visible:outline-2 focus-visible:outline-ring"
						>
							{worldGauges.map((gauge) => (
								<section
									key={gauge.key}
									className="flex shrink-0 flex-col gap-1.5"
								>
									<h4 className="text-xs font-medium text-muted-foreground">
										{gauge.label}
									</h4>
									<HorizontalBars
										rows={[...worlds.entries()].map(([world, figures]) => ({
											key: world,
											label: world,
											value: figures[gauge.key] ?? null,
										}))}
										label={`${gauge.label} by world`}
										format={gauge.format}
										decimals={gauge.decimals}
										locale={props.locale}
									/>
								</section>
							))}
						</div>
					</GameQueryState>
				</ChartPanel>
				<ChartPanel title="Mobs" size="main" className="h-full">
					<GameQueryState
						{...state}
						layout="chart"
						empty={mobs.length === 0}
						emptyMessage="No mob data in this range."
					>
						<div
							role="region"
							aria-label="Mobs by count"
							tabIndex={0}
							className="h-full min-h-0 overflow-y-auto pr-1 focus-visible:outline-2 focus-visible:outline-ring"
						>
							<HorizontalBars
								rows={mobRows}
								label="Mob count by type"
								format="number"
								decimals={0}
								locale={props.locale}
							/>
						</div>
					</GameQueryState>
				</ChartPanel>
			</PanelGrid>
		</>
	)
}
