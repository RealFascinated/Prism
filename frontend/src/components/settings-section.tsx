import type { ReactNode } from "react"
import { cn } from "cn"

type SettingsSectionProps = {
	title: string
	description?: string
	action?: ReactNode
	children: ReactNode
	className?: string
}

export function SettingsSection({
	title,
	description,
	action,
	children,
	className,
}: SettingsSectionProps) {
	return (
		<section className={cn("flex flex-col gap-4", className)}>
			<div className="flex items-start justify-between gap-3">
				<div className="flex min-w-0 flex-col gap-0.5">
					<h2 className="text-[15px] font-semibold">{title}</h2>
					{description && (
						<p className="text-muted-foreground">{description}</p>
					)}
				</div>
				{action}
			</div>
			{children}
		</section>
	)
}

export function SettingsList({ children }: { children: ReactNode }) {
	return (
		<ul className="divide-y overflow-hidden rounded-lg border bg-card">
			{children}
		</ul>
	)
}
