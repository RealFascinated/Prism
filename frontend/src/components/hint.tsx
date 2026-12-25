import type { ReactElement, ReactNode } from "react"
import {
	Tooltip,
	TooltipContent,
	TooltipTrigger,
} from "@/components/ui/tooltip"

type HintProps = {
	content: ReactNode
	className?: string
	children: ReactElement
}

/** Shows `content` in a tooltip when the single child element is hovered or focused. */
export function Hint({ content, className, children }: HintProps) {
	return (
		<Tooltip>
			<TooltipTrigger render={children} />
			<TooltipContent className={className}>{content}</TooltipContent>
		</Tooltip>
	)
}
