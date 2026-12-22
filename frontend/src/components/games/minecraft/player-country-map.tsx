import { useQuery } from "@tanstack/react-query"
import { useId, useState } from "react"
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
	countryShapes,
	countryValuesOf,
	mapViewBox,
	shadeOf,
	shadeRangesOf,
} from "@/lib/country-map"
import { countryName } from "@/lib/game-values"
import {
	cohortTemplate,
	entrantGroups,
	groupLabelOf,
	isBuilding,
	missingGroups,
	orderedGroups,
	playerQuery,
} from "@/lib/queries/players"
import { cn } from "cn"
import {
	figure,
	panelTableClassName,
	processingMessage,
	TablePanel,
} from "./page-kit"
import type { PlayerSectionProps } from "./player-activity"

/** The fill of each colour class, lowest first; a country with no players uses the muted fill. */
const shadeClassNames = [
	"fill-chart-1/15",
	"fill-chart-1/30",
	"fill-chart-1/50",
	"fill-chart-1/70",
	"fill-chart-1/90",
] as const

/** The swatch of each colour class in the legend, matching `shadeClassNames`. */
const swatchClassNames = [
	"bg-chart-1/15",
	"bg-chart-1/30",
	"bg-chart-1/50",
	"bg-chart-1/70",
	"bg-chart-1/90",
] as const

/**
 * New players by country: a choropleth of the range's new players over the world, with the same
 * country rows as a table under it. Countries with no new players stay muted; Unknown and other
 * groups without a country have no outline and appear in the table only.
 *
 * @param props.section the page's section props
 */
export function CountryMapCard({ section }: { section: PlayerSectionProps }) {
	const tableId = useId()
	const [hoveredCode, setHoveredCode] = useState<string | null>(null)
	const query = useQuery({
		...playerQuery(
			section.projectId,
			cohortTemplate(section.serverId, "country"),
			section.range
		),
		enabled: section.ready && section.disabledMessage === undefined,
		refetchInterval: section.refetchInterval,
	})
	const groups = query.data
		? orderedGroups(entrantGroups(query.data, "country"))
		: []
	const values = countryValuesOf(groups)
	const maximum = Math.max(0, ...values.values())
	const ranges = shadeRangesOf(maximum)
	const building = query.data !== undefined && isBuilding(query.data)
	const labelOf = (code: string, name: string) => {
		const value = values.get(code)
		return value === undefined
			? `${name}: no new players`
			: `${name}: ${figure(value, "number", 0, section.locale)} new players`
	}
	const hoveredShape = countryShapes.find((shape) => shape.code === hoveredCode)

	return (
		<TablePanel title="New players by country">
			<GameQueryState
				layout="table"
				pending={!section.ready || query.isPending}
				error={query.error}
				onRetry={() => void query.refetch()}
				disabledMessage={section.disabledMessage}
				notices={building ? [processingMessage] : []}
				empty={groups.length === 0}
				emptyMessage={
					building ? processingMessage : "No new players in this range."
				}
			>
				<div className="flex flex-col gap-3 px-4 pb-4">
					<svg
						viewBox={mapViewBox}
						role="img"
						tabIndex={0}
						aria-label="Map of new players by country"
						aria-description="More saturated colours show more new players. Exact counts are in the table below."
						aria-details={tableId}
						className="h-auto w-full focus-visible:outline-2 focus-visible:outline-ring"
					>
						{countryShapes.map((shape) => {
							const name = countryName(shape.code, section.locale)
							const value = values.get(shape.code)
							const shade = value === undefined ? null : shadeOf(value, maximum)
							const label = labelOf(shape.code, name)
							return (
								<path
									key={shape.code}
									d={shape.path}
									fillRule="evenodd"
									aria-hidden="true"
									className={cn(
										"stroke-background stroke-[0.3]",
										shade === null ? "fill-muted" : shadeClassNames[shade]
									)}
									onMouseEnter={() => setHoveredCode(shape.code)}
									onMouseLeave={() => setHoveredCode(null)}
								>
									<title>{label}</title>
								</path>
							)
						})}
					</svg>
					<ul
						aria-label="Legend"
						className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-muted-foreground"
					>
						{ranges.map((range, index) => (
							<li key={range.lower} className="flex items-center gap-1.5">
								<span
									aria-hidden="true"
									className={cn("size-3 rounded-sm", swatchClassNames[index])}
								/>
								{range.lower === range.upper
									? figure(range.lower, "number", 0, section.locale)
									: `${figure(range.lower, "number", 0, section.locale)}–${figure(range.upper, "number", 0, section.locale)}`}
							</li>
						))}
						<li className="flex items-center gap-1.5">
							<span aria-hidden="true" className="size-3 rounded-sm bg-muted" />
							No new players
						</li>
					</ul>
					<p className="min-h-5 text-sm tabular-nums">
						{hoveredShape
							? labelOf(
									hoveredShape.code,
									countryName(hoveredShape.code, section.locale)
								)
							: ""}
					</p>
				</div>
				<Table id={tableId} className={panelTableClassName}>
					<caption className="sr-only">New players by country</caption>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Country</TableHead>
							<TableHead scope="col" className="text-right">
								Players
							</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{groups.map((group) => (
							<TableRow key={group.group}>
								<TableCell className="font-medium">
									{missingGroups.has(group.group)
										? groupLabelOf(group.group)
										: countryName(group.group, section.locale)}
								</TableCell>
								<TableCell className="text-right tabular-nums">
									{figure(group.cohortSize, "number", 0, section.locale)}
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</GameQueryState>
		</TablePanel>
	)
}
