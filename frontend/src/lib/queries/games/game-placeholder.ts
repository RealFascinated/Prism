import { hashKey, type QueryMeta } from "@tanstack/react-query"

/**
 * Keep the last answer while the range or snapshot changes. The scope excludes those
 * moving values so a different project, server or metric cannot inherit the answer.
 *
 * @param identity the stable parts of the query
 */
export function gamePlaceholder(...identity: unknown[]) {
	const gameScope = hashKey(identity)
	return {
		meta: { gameScope },
		placeholderData: <TAnswer>(
			previousData: TAnswer | undefined,
			previousQuery: { meta?: QueryMeta } | undefined
		) =>
			previousQuery?.meta?.gameScope === gameScope ? previousData : undefined,
	}
}
