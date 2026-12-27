import { createFileRoute } from "@tanstack/react-router"
import { AccessTokensSection } from "@/components/security/access-tokens-section"
import { PageHeader } from "@/components/shell/page-header"
import { accessTokensQuery } from "@/lib/queries/workspace/settings"
import { pageTitle } from "@/lib/page-title"

export const Route = createFileRoute("/_app/access-tokens")({
	loader: ({ context }) =>
		context.queryClient.ensureQueryData(accessTokensQuery),
	head: () => ({ meta: [{ title: pageTitle("Access tokens") }] }),
	component: AccessTokensPage,
})

function AccessTokensPage() {
	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Access tokens" />
			<div className="max-w-3xl">
				<AccessTokensSection />
			</div>
		</div>
	)
}
