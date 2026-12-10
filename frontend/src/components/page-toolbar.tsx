import type { ReactNode } from "react"

type PageToolbarProps = {
	start?: ReactNode
	children?: ReactNode
}

/**
 * Sticky bar under the app header: `start` on the left, controls on the right, wrapping to two rows when narrow.
 * Its bottom padding is the only gap (tighter below `md`, where the shell padding is 12px instead of 16px) to the content below; the negative bottom margin cancels the parent's flex gap.
 */
export function PageToolbar({ start, children }: PageToolbarProps) {
	return (
		<div className="sticky -top-3 z-20 -mx-3 -mt-3 -mb-4 flex min-h-8 flex-wrap items-center justify-between gap-x-4 gap-y-1.5 bg-background px-3 py-2 md:-top-4 md:-mx-4 md:-mt-4 md:gap-y-2 md:p-4">
			<div className="flex min-w-0 flex-wrap items-center gap-2 empty:hidden">
				{start}
			</div>
			<div className="ml-auto flex flex-wrap items-center justify-end gap-1.5">
				{children}
			</div>
		</div>
	)
}
