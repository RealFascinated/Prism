import type { ReactNode } from "react"

/**
 * One row of a settings list. The row chrome is shared so every settings list keeps
 * the same padding and wrapping; the children are that list's own cells.
 */
export function SettingsRow({ children }: { children: ReactNode }) {
	return (
		<li className="flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
			{children}
		</li>
	)
}

/**
 * A settings row for one action: its name and what it does on the left, the button on the right.
 * Danger zones are lists of these.
 *
 * @param props.children the action's button
 */
export function SettingsActionRow({
	title,
	description,
	children,
}: {
	title: string
	description: ReactNode
	children: ReactNode
}) {
	return (
		<SettingsRow>
			<div className="flex min-w-0 flex-1 flex-col gap-0.5">
				<span className="font-medium">{title}</span>
				<span className="max-w-xl text-muted-foreground">{description}</span>
			</div>
			{children}
		</SettingsRow>
	)
}

/** The leading cell of a settings row: who or what the row is about, with a muted line under it. */
export function SettingsIdentity({
	title,
	detail,
}: {
	title: ReactNode
	detail: ReactNode
}) {
	return (
		<div className="flex min-w-0 flex-1 flex-col leading-tight max-sm:basis-full">
			<span className="truncate font-medium">{title}</span>
			<span className="truncate text-xs text-muted-foreground">{detail}</span>
		</div>
	)
}
