import { pageTitle } from "@/lib/page-title"
import { createFileRoute, redirect } from "@tanstack/react-router"
import { useState } from "react"
import { CreateOrgDialog } from "@/components/shell/create-org-dialog"
import { EmptyState } from "@/components/shared/empty-state"
import { Button } from "@/components/ui/button"
import { orgLandingTarget } from "@/lib/project/org-landing"
import { resolveOrgSlug } from "@/lib/project/project-lookup"
import { orgsQuery } from "@/lib/queries/workspace/orgs"
import { readRememberedOrg } from "@/lib/project/selected-project"

export const Route = createFileRoute("/_app/")({
	head: () => ({ meta: [{ title: pageTitle("Home") }] }),
	beforeLoad: async ({ context }) => {
		const orgs = await context.queryClient.ensureQueryData(orgsQuery)
		const orgSlug = resolveOrgSlug(orgs, "", readRememberedOrg())
		const org = orgs.find((candidate) => candidate.slug === orgSlug)
		if (org) {
			throw redirect(await orgLandingTarget(context.queryClient, org))
		}
	},
	component: Home,
})

function Home() {
	const [createOpen, setCreateOpen] = useState(false)

	return (
		<>
			<EmptyState
				title="No organisations yet"
				description="Create an organisation to start adding projects."
			>
				<Button onClick={() => setCreateOpen(true)}>Create organisation</Button>
			</EmptyState>
			<CreateOrgDialog open={createOpen} onOpenChange={setCreateOpen} />
		</>
	)
}
