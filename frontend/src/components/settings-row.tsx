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
