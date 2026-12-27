import { useQueries } from "@tanstack/react-query"
import { useEffect, useRef } from "react"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import type { serverAnalyticsQuery } from "@/lib/queries/servers/server-analytics"

type ServerQuery = ReturnType<typeof serverAnalyticsQuery>

/**
 * Parallel queries get new observers when their keys change, so useQueries cannot
 * supply the previous data. Match each line by scope even if the chart order changes.
 *
 * @param options the metrics for one chart group or table
 */
export function useServerQueries(options: { queries: ServerQuery[] }) {
	const previous = useRef(new Map<string, GameAnalyticsResponse>())
	const results = useQueries({
		queries: options.queries.map((query) => {
			const scope = query.meta?.gameScope
			return {
				...query,
				placeholderData: () =>
					typeof scope === "string" ? previous.current.get(scope) : undefined,
			}
		}),
	})
	useEffect(() => {
		const answers = new Map<string, GameAnalyticsResponse>()
		for (const [index, query] of options.queries.entries()) {
			const answer = results[index].data
			const scope = query.meta?.gameScope
			if (typeof scope === "string" && answer !== undefined) {
				answers.set(scope, answer)
			}
		}
		previous.current = answers
	}, [options.queries, results])
	return results
}
