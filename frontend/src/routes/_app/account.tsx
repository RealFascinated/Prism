import { createFileRoute } from "@tanstack/react-router"
import { PageHeader } from "@/components/shell/page-header"
import { TwoFactorSection } from "@/components/security/two-factor-section"
import { twoFactorStatusQuery } from "@/lib/queries/workspace/auth"
import { pageTitle } from "@/lib/page-title"

export const Route = createFileRoute("/_app/account")({
	loader: ({ context }) =>
		context.queryClient.ensureQueryData(twoFactorStatusQuery),
	head: () => ({ meta: [{ title: pageTitle("Security") }] }),
	component: AccountPage,
})

function AccountPage() {
	return (
		<div className="flex flex-col gap-5">
			<PageHeader title="Security" />
			<div className="max-w-3xl">
				<TwoFactorSection />
			</div>
		</div>
	)
}
