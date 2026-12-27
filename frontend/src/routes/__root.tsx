import type { QueryClient } from "@tanstack/react-query"
import {
	HeadContent,
	Scripts,
	createRootRouteWithContext,
} from "@tanstack/react-router"
import { Suspense, lazy } from "react"

import { NotFoundPage } from "@/components/shell/error-page"
import { LocaleProvider } from "@/components/providers/locale-provider"
import { ThemeProvider } from "@/components/providers/theme-provider"
import { Toaster } from "@/components/providers/toaster"
import { TooltipProvider } from "@/components/ui/tooltip"
import { getRequestLocale } from "@/lib/format/locale"
import { pageTitle } from "@/lib/page-title"
import { getPublicOrigin } from "@/lib/origin"
import { getSavedTheme, systemThemeScript } from "@/lib/theme"
import appCss from "../styles.css?url"

const DevTools = lazy(() => import("@/components/shell/dev-tools"))

export const Route = createRootRouteWithContext<{ queryClient: QueryClient }>()(
	{
		loader: async () => ({
			theme: await getSavedTheme(),
			origin: await getPublicOrigin(),
			locale: await getRequestLocale(),
		}),
		head: ({ match }) => ({
			meta: [
				{
					charSet: "utf-8",
				},
				{
					name: "viewport",
					content: "width=device-width, initial-scale=1",
				},
				{
					title: match._notFound ? pageTitle("Page not found") : "Prism",
				},
			],
			links: [
				{ rel: "icon", type: "image/svg+xml", href: "/prism.svg" },
				{
					rel: "apple-touch-icon",
					sizes: "180x180",
					href: "/apple-touch-icon.png",
				},
				{
					rel: "stylesheet",
					href: appCss,
				},
			],
		}),
		notFoundComponent: NotFoundPage,
		shellComponent: RootDocument,
	}
)

function RootDocument({ children }: { children: React.ReactNode }) {
	const { theme, locale } = Route.useLoaderData()

	return (
		<html
			lang="en"
			className={theme === "dark" ? "dark" : undefined}
			suppressHydrationWarning
		>
			<head>
				<HeadContent />
				{theme === "system" && (
					<script dangerouslySetInnerHTML={{ __html: systemThemeScript }} />
				)}
			</head>
			<body>
				<LocaleProvider locale={locale}>
					<ThemeProvider initialTheme={theme}>
						<TooltipProvider>{children}</TooltipProvider>
						<Toaster />
					</ThemeProvider>
				</LocaleProvider>
				{import.meta.env.DEV && (
					<Suspense>
						<DevTools />
					</Suspense>
				)}
				<Scripts />
			</body>
		</html>
	)
}
