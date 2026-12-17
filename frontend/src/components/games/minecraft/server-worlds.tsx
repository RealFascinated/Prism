import { useQueries, useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table"
import {
	serverAnalyticsQuery,
	serverGauge,
	serverGaugeTemplate,
	tableRows,
} from "@/lib/queries/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers"
import type { TimeRange } from "@/lib/time-range"
import {
	PanelGrid,
	SectionHeading,
	TablePanel,
	figure,
	panelTableClassName,
} from "./page-kit"

/** The props of the worlds card: the server and the range its latest readings are taken over. */
export type ServerWorldsProps = {
	projectId: string
	server: MinecraftServer
	serverId: string
	range: TimeRange
	refetchInterval: number | false
	locale: string
}

/** The per-world gauges, in the order their columns show. */
const worldGauges = [
	{
		key: "chunks",
		metric: serverGauge.worldChunks,
		format: "number",
		decimals: 0,
	},
	{
		key: "entities",
		metric: serverGauge.worldEntities,
		format: "number",
		decimals: 0,
	},
	{
		key: "size",
		metric: serverGauge.worldSizeBytes,
		format: "bytes",
		decimals: 1,
	},
] as const

/**
 * The per-world and per-mob tables: each world's latest chunks, entities and size, and the latest
 * count of each mob type. Each world is one row keyed by its name, so two worlds never merge.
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
				<TablePanel title="Worlds" className="h-full">
					<GameQueryState
						{...state}
						layout="table"
						empty={worlds.size === 0}
						emptyMessage="No world data in this range."
					>
						<Table className={panelTableClassName}>
							<TableHeader>
								<TableRow>
									<TableHead>World</TableHead>
									<TableHead className="text-right">Chunks</TableHead>
									<TableHead className="text-right">Entities</TableHead>
									<TableHead className="text-right">Size</TableHead>
								</TableRow>
							</TableHeader>
							<TableBody>
								{[...worlds.entries()].map(([world, figures]) => (
									<TableRow key={world}>
										<TableCell>{world}</TableCell>
										{worldGauges.map((gauge) => (
											<TableCell
												key={gauge.key}
												className="text-right tabular-nums"
											>
												{figure(
													figures[gauge.key] ?? null,
													gauge.format,
													gauge.decimals,
													props.locale
												)}
											</TableCell>
										))}
									</TableRow>
								))}
							</TableBody>
						</Table>
					</GameQueryState>
				</TablePanel>
				<TablePanel title="Mobs" className="h-full">
					<GameQueryState
						{...state}
						layout="table"
						empty={mobs.length === 0}
						emptyMessage="No mob data in this range."
					>
						<Table className={panelTableClassName}>
							<TableHeader>
								<TableRow>
									<TableHead>Mob type</TableHead>
									<TableHead className="text-right">Count</TableHead>
								</TableRow>
							</TableHeader>
							<TableBody>
								{mobs.map((row) => (
									<TableRow key={String(row.keys[0])}>
										<TableCell>{String(row.keys[0] ?? "")}</TableCell>
										<TableCell className="text-right tabular-nums">
											{figure(row.value, "number", 0, props.locale)}
										</TableCell>
									</TableRow>
								))}
							</TableBody>
						</Table>
					</GameQueryState>
				</TablePanel>
			</PanelGrid>
		</>
	)
}
