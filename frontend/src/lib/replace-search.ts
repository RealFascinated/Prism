/**
 * Builds a setter that merges a partial search into the current URL search and replaces the history entry, so
 * filter changes don't pile up in history. It takes the route's navigate rather than calling `useNavigate` itself,
 * so the search type comes from the route the caller passes in and the caller keeps its hook order.
 *
 * @param navigate the route's navigate, created with `useNavigate({ from })`
 */
export function replaceSearchPatcher<TSearch extends object>(
	navigate: (options: {
		search: (previous: TSearch) => TSearch
		replace: true
	}) => unknown
) {
	return (patch: Partial<TSearch>) =>
		void navigate({
			search: (previous) => ({ ...previous, ...patch }),
			replace: true,
		})
}
