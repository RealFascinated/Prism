import { useLocale } from "@/components/locale-provider"
import { Hint } from "@/components/hint"
import { formatClockTime, formatDateTime } from "@/lib/format"
import { footerVisibleClass } from "@/lib/panel-footer"

type PanelFooterProps = {
	summary?: string
	elapsedMs: number
	/** Epoch milliseconds of the last successful fetch. */
	updatedAt: number
}

/** Fixed-height line under every data panel; the show/hide rule lives in `lib/panel-footer.ts`. */
export function PanelFooter({
	summary,
	elapsedMs,
	updatedAt,
}: PanelFooterProps) {
	const locale = useLocale()
	return (
		<div
			className={`hidden h-4 shrink-0 items-center justify-between gap-2 text-xs text-muted-foreground tabular-nums ${footerVisibleClass}`}
		>
			<span className="truncate @max-[239px]:hidden">
				{summary && `${summary} · `}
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
