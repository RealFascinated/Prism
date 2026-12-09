import type { ReactNode } from "react"

type PageHeaderProps = {
	title: string
	description?: string
	children?: ReactNode
}

export function PageHeader({ title, description, children }: PageHeaderProps) {
	return (
		<div className="flex items-end justify-between gap-3">
			<div className="flex min-w-0 flex-col gap-0.5">
				<h1 className="truncate text-xl leading-7 font-semibold">{title}</h1>
				{description && <p className="text-muted-foreground">{description}</p>}
			</div>
			{children}
		</div>
	)
}
