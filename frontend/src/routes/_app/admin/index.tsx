import { createFileRoute } from "@tanstack/react-router"
import { GeoStatusPanel } from "@/components/admin/geo-status-panel"
import { PageHeader } from "@/components/shell/page-header"
import { pageTitle } from "@/lib/page-title"
import { adminGeoStatusQuery } from "@/lib/queries/workspace/admin"

export const Route = createFileRoute("/_app/admin/")({
	head: () => ({ meta: [{ title: pageTitle("Overview") }] }),
	loader: ({ context }) =>
		context.queryClient.ensureQueryData(adminGeoStatusQuery),
	component: AdminOverviewPage,
})

function AdminOverviewPage() {
	const geo = Route.useLoaderData()

	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Overview" />
			<div className="max-w-3xl">
				<GeoStatusPanel status={geo} />
			</div>
		</div>
	)
}
