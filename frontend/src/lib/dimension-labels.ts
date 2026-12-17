/**
 * A display name for one dimension value. `detail` is secondary text such as a short ID, and `unresolved` marks a value
 * the registry could not name, so the UI can show it as such instead of hiding it.
 */
export type DimensionLabel = {
	name: string
	detail?: string
	note?: string
	unresolved?: boolean
}

export type DimensionLabelResolver = (value: string) => DimensionLabel

const resolvers = new Map<string, DimensionLabelResolver>()

/**
 * Registers the resolver for one dimension. Components look labels up through this registry so generic UI never
 * names a game's dimensions; a dimension without a resolver shows its raw value.
 *
 * @param dimension the dimension key, such as `server`
 * @param resolver names a value of that dimension
 */
export function registerDimensionLabelResolver(
	dimension: string,
	resolver: DimensionLabelResolver
) {
	resolvers.set(dimension, resolver)
}

/**
 * One line of text for a label: the name, then the detail in parentheses, then the note. The detail keeps
 * same-named values apart, so two servers called "lobby" read differently.
 *
 * @param label the label to flatten
 * @returns the text shown in lists, legends and tooltips
 */
export function dimensionLabelText(label: DimensionLabel): string {
	const withDetail = label.detail
		? `${label.name} (${label.detail})`
		: label.name
	return label.note ? `${withDetail} · ${label.note}` : withDetail
}

/**
 * Names one value of a dimension. Unregistered dimensions return `undefined`, so callers keep the raw value.
 *
 * @param dimension the dimension key
 * @param value the raw value, such as a UUID
 * @returns the label, or `undefined` when no resolver is registered for the dimension
 */
export function resolveDimensionLabel(
	dimension: string,
	value: string
): DimensionLabel | undefined {
	return resolvers.get(dimension)?.(value)
}
