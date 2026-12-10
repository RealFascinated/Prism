/** The item with this URL slug; the one slug lookup shared by route loaders and components. */
export function findBySlug<TItem extends { slug: string }>(
	items: readonly TItem[],
	slug: string
): TItem | undefined {
	return items.find((item) => item.slug === slug)
}

/**
 * The org slug to treat as selected: the one in the URL, else the remembered one while
 * it is still in the list, else the first org (the default landing org).
 *
 * @return the slug, or an empty string when the user has no orgs
 */
export function resolveOrgSlug(
	orgs: readonly { slug: string }[],
	routeSlug: string,
	rememberedSlug: string | null
): string {
	if (routeSlug) {
		return routeSlug
	}
	return (
		findBySlug(orgs, rememberedSlug ?? "")?.slug ?? orgs.at(0)?.slug ?? ""
	)
}
