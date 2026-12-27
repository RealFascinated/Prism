import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/games/game-query-state"
import { presenceStateProps } from "@/components/games/minecraft/network/network-stats"
import {
	BarList,
	CountryLabel,
	ListPanel,
	PanelGrid,
	figure,
} from "@/components/games/minecraft/page-kit"
import { formatValue } from "@/lib/format/formats"
import {
	platformName,
	unattributedLabel,
	unknownLabel,
} from "@/lib/games/game-values"
import { acquisitionRows, type ShareRow } from "@/lib/games/network-stats"
import {
	acquisitionOf,
	presenceQuery,
	type PresencePin,
} from "@/lib/queries/servers/network"
import {
	domainDisplayNames,
	minecraftDomainsQuery,
} from "@/lib/queries/servers/domains"
import { playerScope } from "@/lib/queries/players/players"
import type { TimeRange } from "@/lib/format/time-range"

/** The first-touch dimensions the acquisition cards break the retained players down by. */
type AcquisitionDimension = "platform" | "country" | "join_host"

/** The label of the remainder row: the players in groups the card does not list. */
const otherLabel = "Other"

/**
 * The display text of a join host: the admin's display name when the domain has one, else the raw
 * host, so an unlabelled entry still shows what it joined through.
 *
 * @param host the join host from the answer
 * @param displayNames the display names of the project's domains, by host
 */
export function domainLabel(
	host: string,
	displayNames: ReadonlyMap<string, string>
): string {
	return displayNames.get(host) ?? host
}

type AcquisitionCardProps = {
	projectId: string
	serverId: string | undefined
	pin: PresencePin
	/** The range the membership is read over; `window` counts the actors active in it. */
	range: TimeRange
	membership: "retained" | "window"
	dimension: AcquisitionDimension
	title: string
	locale: string
	/** Names a value; platforms and countries are named without it. */
	labelOf?: (value: string) => string
}

const columnTitles: Record<AcquisitionDimension, string> = {
	platform: "Platform",
	country: "Country",
	join_host: "Domain",
}

/**
 * One acquisition card: the players of the membership grouped by their first-touch value. Shares are
 * taken against the whole scoped population, so the rows never add up to a re-normalised top N.
 *
 * @param props the card's dimension, membership, range, pin and label mapping
 */
export function AcquisitionCard(props: AcquisitionCardProps) {
	const query = useQuery({
		...presenceQuery(props.projectId, {
			template: playerScope(props.serverId),
			range: props.range,
			presence: {
				measure: "acquisition_breakdown",
				membership: props.membership,
				limit: 10,
			},
			acquisitionDimension: props.dimension,
			pin: props.pin,
		}),
	})
	const response = query.data
	const acquisition =
		response === undefined ? undefined : acquisitionOf(response)
	const rows: ShareRow[] =
		acquisition === undefined
			? []
			: acquisitionRows(acquisition, otherLabel, unknownLabel)
	const state = presenceStateProps(query, response, rows.length > 0)
	const labelOf = (value: string) => {
		if (value === unattributedLabel || value.toLowerCase() === "unknown") {
			return unknownLabel
		}
		if (value === otherLabel) {
			return otherLabel
		}
		if (props.dimension === "country") {
			return <CountryLabel code={value} locale={props.locale} />
		}
		return props.labelOf ? props.labelOf(value) : platformName(value)
	}
	return (
		<ListPanel title={props.title} className="h-full">
			<GameQueryState {...state}>
				<BarList
					header={[columnTitles[props.dimension], "Players", "Share"]}
					rows={rows.map((row) => ({
						key: row.label,
						label: labelOf(row.label),
						weight: row.count,
						cells: [
							figure(row.count, "number", 0, props.locale),
							row.share === null
								? "–"
								: formatValue(row.share, "percent_unit", 1, props.locale),
						],
					}))}
				/>
			</GameQueryState>
		</ListPanel>
	)
}

export type NetworkRankingsProps = {
	projectId: string
	serverId: string | undefined
	pin: PresencePin
	locale: string
}

/**
 * The Acquisition section: platform, country and join domain of the retained players. The domain
 * names are read only to label the rows; the counts come from the breakdown itself.
 *
 * @param props the section's pin and filter
 */
export function NetworkRankings(props: NetworkRankingsProps) {
	const domains = useQuery(minecraftDomainsQuery(props.projectId))
	const displayNames = domainDisplayNames(domains.data ?? [])
	const shared = {
		projectId: props.projectId,
		serverId: props.serverId,
		pin: props.pin,
		range: { from: props.pin.historyFrom, to: props.pin.asOf },
		membership: "retained" as const,
		locale: props.locale,
	}
	return (
		<PanelGrid columns={3}>
			<AcquisitionCard {...shared} dimension="platform" title="Platform" />
			<AcquisitionCard {...shared} dimension="country" title="Countries" />
			<AcquisitionCard
				{...shared}
				dimension="join_host"
				title="Join domains"
				labelOf={(host) => domainLabel(host, displayNames)}
			/>
		</PanelGrid>
	)
}
