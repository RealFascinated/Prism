import { Globe } from "lucide-react"
import flagCodes from "@/lib/flag-codes.json"
import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import { presenceStateProps } from "./network-stats"
import { BarList, ListPanel, PanelGrid, figure } from "./page-kit"
import { formatValue } from "@/lib/formats"
import {
	countryName,
	platformName,
	unattributedLabel,
	unknownLabel,
} from "@/lib/game-values"
import { acquisitionRows, type ShareRow } from "@/lib/network-stats"
import {
	acquisitionOf,
	presenceQuery,
	type PresencePin,
} from "@/lib/queries/network"
import { minecraftDomainsQuery } from "@/lib/queries/domains"
import { playerScope } from "@/lib/queries/players"
import type { TimeRange } from "@/lib/time-range"

/** The first-touch dimensions the acquisition cards break the retained players down by. */
export type AcquisitionDimension = "platform" | "country" | "join_host"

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

const countriesWithFlags = new Set(flagCodes)

function CountryLabel({ code, locale }: { code: string; locale: string }) {
	return (
		<span className="flex items-center gap-2">
			{countriesWithFlags.has(code) ? (
				<img
					src={`/flags/${code.toLowerCase()}.svg`}
					alt=""
					width={20}
					height={15}
					className="shrink-0 rounded-[2px] ring-1 ring-foreground/10"
				/>
			) : (
				<Globe aria-hidden className="h-4 w-5 shrink-0 text-muted-foreground" />
			)}
			<span className="truncate">{countryName(code, locale)}</span>
		</span>
	)
}

/** The props of an acquisition card. */
type AcquisitionCardProps = {
	projectId: string
	serverId: string | undefined
	pin: PresencePin
	/** The range the membership is read over; `window` counts the actors active in it. */
	range: TimeRange
	membership: "retained" | "window"
	dimension: AcquisitionDimension
	title: string
	refetchInterval: number | false
	locale: string
	/** Names a value; platforms and countries are named without it. */
	labelOf?: (value: string) => string
}

/** The title of each dimension's label column. */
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
		refetchInterval: props.refetchInterval,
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
		if (props.dimension === "country") {
			return <CountryLabel code={value} locale={props.locale} />
		}
		if (
			value === otherLabel ||
			value === unattributedLabel ||
			value === unknownLabel
		) {
			return value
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

/** The props of the acquisition section: the page's network pin and filters. */
export type NetworkRankingsProps = {
	projectId: string
	serverId: string | undefined
	pin: PresencePin
	refetchInterval: number | false
	locale: string
}

/**
 * The Acquisition section: platform, country and join domain of the retained players. The domain
 * names are read only to label the rows; the counts come from the breakdown itself.
 *
 * @param props the section's pin, filter and refresh state
 */
export function NetworkRankings(props: NetworkRankingsProps) {
	const domains = useQuery(minecraftDomainsQuery(props.projectId))
	const displayNames = new Map(
		(domains.data ?? []).flatMap((domain): [string, string][] =>
			domain.display_name === undefined
				? []
				: [[domain.host, domain.display_name]]
		)
	)
	const shared = {
		projectId: props.projectId,
		serverId: props.serverId,
		pin: props.pin,
		range: { from: props.pin.historyFrom, to: props.pin.asOf },
		membership: "retained" as const,
		refetchInterval: props.refetchInterval,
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
