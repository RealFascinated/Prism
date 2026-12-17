import { useQuery } from "@tanstack/react-query"
import { GameQueryState } from "@/components/game-query-state"
import { presenceStateProps } from "./network-stats"
import { PlayerCard, figure } from "./player-activity"
import { formatValue } from "@/lib/formats"
import { unattributedLabel, unknownLabel } from "@/lib/game-values"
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
 * The display text of a platform value. The backend sends `java` or `bedrock`; a missing value
 * keeps its own unknown row.
 *
 * @param value the platform value or one of the unattributed or unknown rows
 */
export function platformLabel(value: string): string {
	const names: Record<string, string> = { java: "Java", bedrock: "Bedrock" }
	return names[value] ?? value
}

/**
 * The display text of a country code, in the page's locale. A value that is not a two-letter code
 * is an unknown row and keeps its label.
 *
 * @param code the ISO 3166 alpha-2 code or an unknown row label
 * @param locale the page locale
 */
export function countryLabel(code: string, locale: string): string {
	if (!/^[A-Z]{2}$/.test(code)) {
		return code
	}
	return new Intl.DisplayNames([locale], { type: "region" }).of(code) ?? code
}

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
	labelOf: (value: string) => string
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
		acquisition === undefined ? [] : acquisitionRows(acquisition, otherLabel)
	const state = presenceStateProps(query, response, rows.length > 0)
	const notices = [
		...state.notices,
		...((acquisition?.incomplete ?? 0) > 0
			? ["Some first entries are still arriving."]
			: []),
	]
	return (
		<PlayerCard title={props.title}>
			<GameQueryState {...state} notices={notices}>
				<ul className="flex flex-col gap-3">
					{rows.map((row) => (
						<li key={row.label} className="flex flex-col gap-1">
							<div className="flex items-baseline justify-between gap-3 text-sm">
								<span className="truncate">
									{row.label === otherLabel ||
									row.label === unattributedLabel ||
									row.label === unknownLabel
										? row.label
										: props.labelOf(row.label)}
								</span>
								<span className="text-muted-foreground tabular-nums">
									{figure(row.count, "number", 0, props.locale)}
									{" · "}
									{row.share === null
										? "–"
										: formatValue(row.share, "percent_unit", 1, props.locale)}
								</span>
							</div>
							<div className="h-1.5 w-full rounded bg-muted">
								<div
									className="h-full rounded bg-chart-1"
									style={{ width: `${Math.min(100, (row.share ?? 0) * 100)}%` }}
								/>
							</div>
						</li>
					))}
				</ul>
			</GameQueryState>
		</PlayerCard>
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
		(domains.data ?? [])
			.filter(
				(domain) =>
					domain.host !== undefined && domain.display_name !== undefined
			)
			.map((domain) => [domain.host as string, domain.display_name as string])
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
		<div className="grid gap-4 md:grid-cols-2 xl:grid-cols-3">
			<AcquisitionCard
				{...shared}
				dimension="platform"
				title="Platform (all time)"
				labelOf={platformLabel}
			/>
			<AcquisitionCard
				{...shared}
				dimension="country"
				title="Countries (all time)"
				labelOf={(code) => countryLabel(code, props.locale)}
			/>
			<AcquisitionCard
				{...shared}
				dimension="join_host"
				title="Domains (all time)"
				labelOf={(host) => domainLabel(host, displayNames)}
			/>
		</div>
	)
}
