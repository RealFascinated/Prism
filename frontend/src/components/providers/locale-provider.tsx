import { createContext, useContext } from "react"

const LocaleContext = createContext("en-US")

export function LocaleProvider({
	locale,
	children,
}: {
	locale: string
	children: React.ReactNode
}) {
	return <LocaleContext value={locale}>{children}</LocaleContext>
}

/** The locale the server chose from the request, the same on server and client. */
export function useLocale() {
	return useContext(LocaleContext)
}
