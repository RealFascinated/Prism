import { LoaderCircleIcon } from "lucide-react"
import type { ReactNode } from "react"
import { Button } from "@/components/ui/button"
import { gameQueryErrorMessage } from "@/lib/game-query-error"
import { cn } from "cn"

/**
 * How a section sits in its card. `chart` fills a fixed-height plot area and centres its messages,
 * so charts in one row keep equal heights in every state; `table` keeps the table flush with the
 * card edges and pads only the messages; `block` pads nothing.
 */
export type GameQueryLayout = "block" | "chart" | "table"

type GameQueryStateProps = {
	/** The section's first load is running. */
	pending: boolean
	/** The section's query error, shown with a retry of this section alone. */
	error: unknown
	onRetry: () => void
	errorMessage?: string
	/** The query answered with no rows or points for the range. */
	empty: boolean
	/** Text for an empty section, when the default is not enough. */
	emptyMessage?: string
	/** A preset the project has switched off; its section shows this text and nothing else. */
	disabledMessage?: string
	/** A metric the installed plugins cannot provide, with the sentence that says how to get it. */
	unavailableMessage?: string
	/** Plain-language notes on the data: partial, lagging, truncated, immature or missing observations. */
	notices?: string[]
	/** The newest data is older than the stale threshold; the caller decides, the section only shows it. */
	stale?: boolean
	layout?: GameQueryLayout
	children: ReactNode
	className?: string
}

/**
 * Wraps one section of a page with its loading, error, empty, disabled and unavailable states.
 * Every section owns its query, so a failed section retries without reloading the others, and
 * nothing unknown is drawn as zero.
 */
export function GameQueryState({
	pending,
	error,
	onRetry,
	errorMessage,
	empty,
	emptyMessage = "No data in this range.",
	disabledMessage,
	unavailableMessage,
	notices = [],
	stale = false,
	layout = "block",
	children,
	className,
}: GameQueryStateProps) {
	const frame = cn(
		layout === "chart" && "flex h-full min-h-0 flex-col",
		layout === "table" && "flex flex-col",
		className
	)
	const message = (text: string) => (
		<div className={frame}>
			<StateText layout={layout}>{text}</StateText>
		</div>
	)
	if (disabledMessage) {
		return message(disabledMessage)
	}
	if (unavailableMessage) {
		return message(unavailableMessage)
	}
	if (error) {
		return (
			<div className={frame}>
				<div
					className={cn(
						"flex flex-col items-start gap-2",
						layout === "chart" && "flex-1 items-center justify-center",
						layout === "table" && "p-4"
					)}
				>
					<StateText layout="block" role="alert">
						{sentence(errorMessage ?? gameQueryErrorMessage(error))}
					</StateText>
					<Button variant="outline" size="sm" onClick={onRetry}>
						Retry
					</Button>
				</div>
			</div>
		)
	}
	if (pending) {
		return (
			<div className={frame}>
				<StateText layout={layout} role="status">
					<LoaderCircleIcon
						aria-hidden
						className="size-4 motion-safe:animate-spin"
					/>
					Loading…
				</StateText>
			</div>
		)
	}
	if (empty) {
		return message(sentence(emptyMessage))
	}
	const notes = [
		...(stale ? ["The newest data is older than expected."] : []),
		...notices,
	]
	return (
		<div className={cn("flex flex-col gap-2", frame)}>
			{notes.length > 0 && (
				<div
					className={cn(
						"flex flex-col gap-0.5 text-xs text-muted-foreground",
						layout === "table" && "px-4 pt-3",
						stale && "[&>p:first-child]:text-destructive"
					)}
				>
					{notes.map((note) => (
						<p key={note}>{note}</p>
					))}
				</div>
			)}
			{layout === "chart" ? (
				<div className="min-h-0 flex-1">{children}</div>
			) : (
				children
			)}
		</div>
	)
}

function sentence(text: string) {
	return /[.!?…]$/.test(text) ? text : `${text}.`
}

function StateText({
	layout,
	role,
	children,
}: {
	layout: GameQueryLayout
	role?: "alert" | "status"
	children: ReactNode
}) {
	return (
		<p
			role={role}
			className={cn(
				"text-sm text-muted-foreground",
				role === "status" && "flex items-center gap-2",
				layout === "chart" && "flex flex-1 items-center justify-center",
				layout === "table" && "p-4"
			)}
		>
			{children}
		</p>
	)
}
