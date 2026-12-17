import { useQuery } from "@tanstack/react-query"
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
	clientBrandProperty,
	clientShareRows,
	clientTemplate,
	clientVersionProperty,
	playerQuery,
	protocolLabelOf,
	protocolVersionsQuery,
} from "@/lib/queries/players"
import { figure, panelTableClassName, TablePanel } from "./page-kit"
import type { PlayerSectionProps } from "./player-activity"

/** The plugins that report the client facts: the entry owner, Paper directly or Velocity. */
const clientPluginName = "Prism Paper or Velocity"

/**
 * A table of distinct players by one client property, each counted once per value in range.
 * Players whose entry owner reports no value fall into Unknown; when nothing is reported at all,
 * the table says which plugin provides it.
 *
 * @param props.section the page's section props
 * @param props.title the card title
 * @param props.heading the first column's heading
 * @param props.property the join property to group by
 * @param props.isVersion whether the values are protocol numbers that need release names
 */
function ClientShareCard({
	section,
	title,
	heading,
	property,
	isVersion,
}: {
	section: PlayerSectionProps
	title: string
	heading: string
	property: string
	isVersion: boolean
}) {
	const enabled = section.ready && section.disabledMessage === undefined
	const query = useQuery({
		...playerQuery(
			section.projectId,
			clientTemplate(section.serverId, property),
			section.range
		),
		enabled,
		refetchInterval: section.refetchInterval,
	})
	const protocols = useQuery({
		...protocolVersionsQuery(),
		enabled: enabled && isVersion,
	})
	const rows = query.data ? clientShareRows(query.data, property) : []
	const reported = rows.some((row) => row.value !== null)
	const labelOf = (value: string | null) => {
		if (value === null) {
			return "Unknown"
		}
		return isVersion ? protocolLabelOf(value, protocols.data ?? []) : value
	}
	return (
		<TablePanel title={title}>
			<GameQueryState
				layout="table"
				pending={
					!section.ready ||
					query.isPending ||
					(isVersion && protocols.isPending)
				}
				error={query.error ?? (isVersion ? protocols.error : null)}
				onRetry={() => {
					void query.refetch()
					void protocols.refetch()
				}}
				disabledMessage={section.disabledMessage}
				unavailablePlugin={
					query.isSuccess && rows.length > 0 && !reported
						? clientPluginName
						: undefined
				}
				empty={rows.length === 0}
				emptyMessage="No players in this range."
			>
				<Table className={panelTableClassName}>
					<caption className="sr-only">
						{title} of the players in this range
					</caption>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">{heading}</TableHead>
							<TableHead scope="col" className="text-right">
								Players
							</TableHead>
							<TableHead scope="col" className="text-right">
								Share
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map((row) => (
							<TableRow key={row.value ?? "unknown"}>
								<TableCell className="font-medium">
									{labelOf(row.value)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.players, "number", 0, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(row.share, "percent_unit", 1, section.locale)}
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}

/**
 * The client versions of the range's players, by release name. Numbers the list does not name show
 * as the number.
 *
 * @param props.section the page's section props
 */
export function ClientVersionsCard({
	section,
}: {
	section: PlayerSectionProps
}) {
	return (
		<ClientShareCard
			section={section}
			title="Client versions"
			heading="Version"
			property={clientVersionProperty}
			isVersion
		/>
	)
}

/**
 * The client brands of the range's players, as the entry owner reports them.
 *
 * @param props.section the page's section props
 */
export function ClientBrandsCard({ section }: { section: PlayerSectionProps }) {
	return (
		<ClientShareCard
			section={section}
			title="Client brands"
			heading="Brand"
			property={clientBrandProperty}
			isVersion={false}
		/>
	)
}
