import type { ReactNode } from "react"

type PageHeaderProps = {
	title: string
	description?: string
	children?: ReactNode
}

/** The page's h1, the same on every page whether it sits in a header or a toolbar. */
export function PageTitle({ children }: { children: string }) {
	return (
		<h1 className="truncate text-xl leading-8 font-semibold">{children}</h1>
	)
}

export function PageHeader({ title, description, children }: PageHeaderProps) {
	return (
		<div className="flex items-start justify-between gap-3">
			<div className="flex min-w-0 flex-col gap-0.5">
				<PageTitle>{title}</PageTitle>
				{description && <p className="text-muted-foreground">{description}</p>}
			</div>
			{children && (
				<div className="flex min-h-8 shrink-0 items-center gap-2">
					{children}
				</div>
			)}
		</div>
	)
}
