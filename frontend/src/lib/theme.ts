import { createServerFn } from "@tanstack/react-start"
import { getCookie } from "@tanstack/react-start/server"

export const themes = ["light", "dark", "system"] as const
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

/** Runs before hydration, so a system-dark visitor never sees a light flash. */
export const systemThemeScript =
	"if(matchMedia('(prefers-color-scheme: dark)').matches){document.documentElement.classList.add('dark')}"
