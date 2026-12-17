import type { ReactNode } from "react"
import { Button } from "@/components/ui/button"
import { Skeleton } from "@/components/ui/skeleton"
import { errorMessage } from "@/lib/api-error"
import { cn } from "cn"

type GameQueryStateProps = {
	/** The section's first load is running. */
	pending: boolean
	/** The section's query error, shown with a retry of this section alone. */
	error: unknown
	onRetry: () => void
	/** The query answered with no rows or points for the range. */
	empty: boolean
	/** Text for an empty section, when the default is not enough. */
	emptyMessage?: string
	/** A preset the project has switched off; its section shows this text and nothing else. */
	disabledMessage?: string
	/** A metric the installed plugins cannot provide, with the plugin that provides it. */
	unavailablePlugin?: string
	/** Plain-language notes on the data: partial, lagging, truncated, immature or missing observations. */
	notices?: string[]
	/** The newest data is older than the stale threshold; the caller decides, the section only shows it. */
	stale?: boolean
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
	empty,
	emptyMessage = "No data in this range.",
	disabledMessage,
	unavailablePlugin,
	notices = [],
	stale = false,
	children,
	className,
}: GameQueryStateProps) {
	if (disabledMessage) {
		return <SectionText className={className}>{disabledMessage}</SectionText>
	}
	if (unavailablePlugin) {
		return (
			<SectionText className={className}>
				Needs the {unavailablePlugin} plugin.
			</SectionText>
		)
	}
	if (error) {
		return (
			<div className={cn("flex flex-col items-start gap-2", className)}>
				<p className="text-sm text-muted-foreground">{errorMessage(error)}</p>
				<Button variant="outline" size="sm" onClick={onRetry}>
					Retry
				</Button>
			</div>
		)
	}
	if (pending) {
		return <Skeleton className={cn("h-48 w-full", className)} />
	}
	if (empty) {
		return <SectionText className={className}>{emptyMessage}</SectionText>
	}
	return (
		<div className={cn("flex flex-col gap-2", className)}>
			{stale && (
				<p className="text-sm text-destructive">
					The newest data is older than expected.
				</p>
			)}
			{notices.map((notice) => (
				<p key={notice} className="text-sm text-muted-foreground">
					{notice}
				</p>
			))}
			{children}
		</div>
	)
}

function SectionText({
	className,
	children,
}: {
	className?: string
	children: ReactNode
}) {
	return (
		<p className={cn("text-sm text-muted-foreground", className)}>{children}</p>
	)
}
