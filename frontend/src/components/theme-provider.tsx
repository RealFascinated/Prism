import {
	createContext,
	useCallback,
	useContext,
	useEffect,
	useMemo,
	useState,
	useSyncExternalStore,
	type ReactNode,
} from "react"
import { themeCookieName, type Theme } from "@/lib/theme"

const darkQuery = "(prefers-color-scheme: dark)"
const oneYearInSeconds = 60 * 60 * 24 * 365

type ThemeContextValue = {
	theme: Theme
	resolvedTheme: "light" | "dark"
	setTheme: (theme: Theme) => void
}

const ThemeContext = createContext<ThemeContextValue | null>(null)

function subscribeToSystemTheme(onChange: () => void) {
	const mediaQuery = window.matchMedia(darkQuery)
	mediaQuery.addEventListener("change", onChange)
	return () => mediaQuery.removeEventListener("change", onChange)
}

function systemPrefersDark() {
	return window.matchMedia(darkQuery).matches
}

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
	const systemDark = useSyncExternalStore(
		subscribeToSystemTheme,
		systemPrefersDark,
		() => false
	)
	const resolvedTheme =
		theme === "system" ? (systemDark ? "dark" : "light") : theme

	useEffect(() => {
		applyTheme(resolvedTheme)
	}, [resolvedTheme])

	const setTheme = useCallback((nextTheme: Theme) => {
		document.cookie = `${themeCookieName}=${nextTheme}; path=/; max-age=${oneYearInSeconds}; samesite=lax`
		setThemeState(nextTheme)
	}, [])

	const value = useMemo(
		() => ({ theme, resolvedTheme, setTheme }),
		[theme, resolvedTheme, setTheme]
	)

	return <ThemeContext value={value}>{children}</ThemeContext>
}

export function useTheme() {
	const context = useContext(ThemeContext)
	if (!context) {
		throw new Error("useTheme must be used inside ThemeProvider")
	}
	return context
}
