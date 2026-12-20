import { createServerFn } from "@tanstack/react-start"
import { getCookie } from "@tanstack/react-start/server"

const themes = ["light", "dark", "system"] as const
export type Theme = (typeof themes)[number]

export const themeCookieName = "prism-theme"

export function isTheme(value: unknown): value is Theme {
	return themes.includes(value as Theme)
}

/** Reads the saved theme on the server so the first render already has the right class. */
export const getSavedTheme = createServerFn({ method: "GET" }).handler(
	(): Theme => {
		const saved = getCookie(themeCookieName)
		return isTheme(saved) ? saved : "system"
	}
)

export const darkQuery = "(prefers-color-scheme: dark)"

export const systemThemeScript = `if(matchMedia('${darkQuery}').matches){document.documentElement.classList.add('dark')}`

export function syncTheme(
	theme: Theme,
	systemDark: Pick<
		MediaQueryList,
		"matches" | "addEventListener" | "removeEventListener"
	>,
	apply: (theme: "light" | "dark") => void
) {
	if (theme !== "system") {
		apply(theme)
		return
	}

	const update = () => apply(systemDark.matches ? "dark" : "light")
	update()
	systemDark.addEventListener("change", update)
	return () => systemDark.removeEventListener("change", update)
}
