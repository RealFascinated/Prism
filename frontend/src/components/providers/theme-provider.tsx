import {
	createContext,
	useCallback,
	useContext,
	useEffect,
	useMemo,
	useState,
	type ReactNode,
} from "react"
import { darkQuery, syncTheme, themeCookieName, type Theme } from "@/lib/theme"

const oneYearInSeconds = 60 * 60 * 24 * 365

type ThemeContextValue = {
	theme: Theme
	setTheme: (theme: Theme) => void
}

const ThemeContext = createContext<ThemeContextValue | null>(null)

function applyTheme(resolvedTheme: "light" | "dark") {
	document.documentElement.classList.toggle("dark", resolvedTheme === "dark")
	let themeColor = document.querySelector<HTMLMetaElement>(
		'meta[name="theme-color"]'
	)
	if (!themeColor) {
		themeColor = document.createElement("meta")
		themeColor.name = "theme-color"
		document.head.appendChild(themeColor)
	}
	themeColor.content = getComputedStyle(document.documentElement)
		.getPropertyValue("--background")
		.trim()
}

/** Keeps the `dark` class on `<html>` in sync with the saved choice and, for `system`, the OS setting. */
export function ThemeProvider({
	initialTheme,
	children,
}: {
	initialTheme: Theme
	children: ReactNode
}) {
	const [theme, setThemeState] = useState(initialTheme)

	useEffect(() => {
		return syncTheme(theme, window.matchMedia(darkQuery), applyTheme)
	}, [theme])

	const setTheme = useCallback((nextTheme: Theme) => {
		document.cookie = `${themeCookieName}=${nextTheme}; path=/; max-age=${oneYearInSeconds}; samesite=lax`
		setThemeState(nextTheme)
	}, [])

	const value = useMemo(() => ({ theme, setTheme }), [theme, setTheme])

	return <ThemeContext value={value}>{children}</ThemeContext>
}

export function useTheme() {
	const context = useContext(ThemeContext)
	if (!context) {
		throw new Error("useTheme must be used inside ThemeProvider")
	}
	return context
}
