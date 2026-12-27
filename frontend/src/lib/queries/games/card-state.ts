/** The fields of a query a card reads to tell loading from failure, and to retry it. */
export type CardQuery = {
	data: unknown
	isPending: boolean
	error: unknown
	refetch: () => unknown
}

/**
 * The loading and failure state of a card that reads several queries. A query gated on another
 * one (`enabled`) never starts while that one has failed, so it stays pending forever; the failure
 * therefore ends the loading state, and the card shows the failure instead.
 *
 * @param queries the queries the card reads, in the order their failure is reported
 * @returns `pending` while nothing has failed and a query is still loading, `error` the first
 * failure (undefined when none), `unavailable` when a failure left a query without data (a failed
 * refresh keeps the figures already loaded), and `onRetry` refetching the failed queries, or all of them when
 * none failed
 */
export function cardQueryState(queries: readonly CardQuery[]) {
	const failed = queries.filter(
		(query) => query.error !== null && query.error !== undefined
	)
	const retried = failed.length > 0 ? failed : queries
	return {
		pending: failed.length === 0 && queries.some((query) => query.isPending),
		error: failed[0]?.error,
		unavailable:
			failed.length > 0 && queries.some((query) => query.data === undefined),
		onRetry: () => {
			for (const query of retried) {
				void query.refetch()
			}
		},
	}
}
