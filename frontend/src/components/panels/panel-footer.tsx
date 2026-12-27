import { useLocale } from "@/components/providers/locale-provider"
import { Hint } from "@/components/shared/hint"
import { formatClockTime, formatDateTime } from "@/lib/format/format"
import { footerVisibleClass } from "@/lib/dashboard/dashboards"
import {
	actorCoverageNotes,
	type ActorCoverage,
} from "@/lib/panels/actor-coverage"

type PanelFooterProps = {
	summary?: string
	/** The coverage of an actors result; its notes follow the summary. */
	coverage?: ActorCoverage
	elapsedMs: number
	/** Epoch milliseconds of the last successful fetch. */
	updatedAt: number
}

/** Fixed-height line under every data panel; the show/hide rule lives in `lib/dashboards.ts`. */
export function PanelFooter({
	summary,
	coverage,
	elapsedMs,
	updatedAt,
}: PanelFooterProps) {
	const locale = useLocale()
	const summaryText = [summary, ...actorCoverageNotes(coverage)]
		.filter(Boolean)
		.join(" · ")
	return (
		<div
			className={`hidden h-4 shrink-0 items-center justify-between gap-2 text-xs text-muted-foreground tabular-nums ${footerVisibleClass}`}
		>
			<span className="truncate @max-[239px]:hidden">
				{summaryText && `${summaryText} · `}
				{Math.round(elapsedMs)} ms
			</span>
			<Hint content={`Updated ${formatDateTime(updatedAt, locale)}`}>
				<span className="ml-auto text-right whitespace-nowrap">
					<span className="@max-[159px]:hidden">updated </span>
					{formatClockTime(updatedAt, locale)}
					<span className="@max-[119px]:hidden"> UTC</span>
				</span>
			</Hint>
		</div>
	)
}
