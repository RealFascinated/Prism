import type { ReactNode } from "react"
import { PageTitle } from "@/components/shell/page-header"
import { PageToolbar } from "@/components/shell/page-toolbar"
import { SendEventsGuide } from "@/components/project/getting-started"
import { useProjectOnboarding } from "@/lib/queries/workspace/project-onboarding"

/**
 * Shows the send-events guide in place of the Overview while the project has never received
 * data, and the Overview once it has. The check keeps polling, so the Overview appears by itself
 * after the first event.
 *
 * @param props.projectId the project from the route
 * @param props.orgSlug the org the project belongs to
 * @param props.projectSlug the project from the route
 * @param props.children the Overview, shown once the project has data
 */
export function ProjectOnboardingGate({
	projectId,
	orgSlug,
	projectSlug,
	children,
}: {
	projectId: string
	orgSlug: string
	projectSlug: string
	children: ReactNode
}) {
	const isNew = useProjectOnboarding(projectId)
	if (!isNew) {
		return children
	}
	return (
		<div className="flex flex-col gap-4">
			<PageToolbar start={<PageTitle>Overview</PageTitle>} />
			<div className="max-w-3xl">
				<SendEventsGuide orgSlug={orgSlug} projectSlug={projectSlug} waiting />
			</div>
		</div>
	)
}
