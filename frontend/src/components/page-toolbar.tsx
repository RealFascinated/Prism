import type { ReactNode } from "react"

type PageToolbarProps = {
	start?: ReactNode
	children?: ReactNode
}

/**
 * Sticky bar under the app header: `start` on the left, controls on the right, wrapping to two rows when narrow.
 * Its bottom padding is the only gap to the content below; the negative bottom margin cancels the parent's flex gap.
 */
export function PageToolbar({ start, children }: PageToolbarProps) {
	return (
		<div className="sticky -top-4 z-20 -mx-4 -mt-4 -mb-4 flex min-h-8 flex-wrap items-center justify-between gap-x-4 gap-y-2 bg-background p-4">
			<div className="flex min-w-0 flex-wrap items-center gap-2">{start}</div>
			<div className="ml-auto flex flex-wrap items-center justify-end gap-1.5">
				{children}
			</div>
		</div>
	)
}
