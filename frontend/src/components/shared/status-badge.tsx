import type { ReactNode } from "react"
import { Badge } from "@/components/ui/badge"
import { cn } from "cn"

const dotClassNames = {
	success: "bg-success",
	warning: "bg-warning",
	neutral: "bg-muted-foreground",
} as const

export type StatusTone = keyof typeof dotClassNames

type StatusBadgeProps = { tone: StatusTone; children: ReactNode }

/** A state shown as a coloured dot next to its name, so the colour is never the only cue. */
export function StatusBadge({ tone, children }: StatusBadgeProps) {
	return (
		<Badge variant="outline" className="gap-1.5">
			<span
				aria-hidden
				className={cn("size-1.5 rounded-full", dotClassNames[tone])}
			/>
			{children}
		</Badge>
	)
}
