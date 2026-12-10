import { useSuspenseQuery } from "@tanstack/react-query"
import { createFileRoute, redirect } from "@tanstack/react-router"
import { useState } from "react"
import { CreateOrgDialog } from "@/components/create-org-dialog"
import { EmptyState } from "@/components/empty-state"
import { Button } from "@/components/ui/button"
import { orgLandingTarget } from "@/lib/org-landing"
import { resolveOrgSlug } from "@/lib/project-lookup"
import { orgsQuery } from "@/lib/queries/orgs"
import { readRememberedOrg } from "@/lib/selected-project"

export const Route = createFileRoute("/_app/")({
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
	useSuspenseQuery(orgsQuery)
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
