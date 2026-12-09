import { useInfiniteQuery, useQuery } from "@tanstack/react-query"
import { useState } from "react"
import { AuditLogTable } from "@/components/audit-log-table"
import { OptionSelect } from "@/components/option-select"
import { SettingsSection } from "@/components/settings-section"
import { TimeRangePicker } from "@/components/time-range-picker"
import {
	type AuditCategory,
	auditCategories,
	auditCategoryOptions,
} from "@/lib/audit"
import { projectsQuery } from "@/lib/queries/orgs"
import { orgAuditEventsQuery, orgMembersQuery } from "@/lib/queries/settings"
import type { TimeRange } from "@/lib/time-range"

const anyValue = "all"

export function OrgAuditLogSection({ orgId }: { orgId: string }) {
	const [category, setCategory] = useState<AuditCategory>("all")
	const [actor, setActor] = useState(anyValue)
	const [project, setProject] = useState(anyValue)
	const [range, setRange] = useState<TimeRange>({ from: "now-30d", to: "now" })
	const members = useQuery(orgMembersQuery(orgId))
	const projects = useQuery(projectsQuery(orgId))

	const events = useInfiniteQuery(
		orgAuditEventsQuery(orgId, {
			action: auditCategories[category].prefix,
			actor: actor === anyValue ? undefined : actor,
			project: project === anyValue ? undefined : project,
			range,
		})
	)

	const actorOptions: Record<string, string> = {
		[anyValue]: "Anyone",
		...Object.fromEntries(
			(members.data ?? []).flatMap((member) =>
				member.userId
					? [[member.userId, member.displayName || (member.email ?? "")]]
					: []
			)
		),
	}
	const projectOptions: Record<string, string> = {
		[anyValue]: "All projects",
		...Object.fromEntries(
			(projects.data ?? []).map((item) => [item.id, item.name])
		),
	}

	return (
		<SettingsSection title="Audit log">
			<div className="flex flex-wrap items-center gap-2">
				<OptionSelect
					aria-label="Category"
					value={category}
					onValueChange={setCategory}
					options={auditCategoryOptions}
				/>
				<OptionSelect
					aria-label="Actor"
					value={actor}
					onValueChange={setActor}
					options={actorOptions}
				/>
				<OptionSelect
					aria-label="Project"
					value={project}
					onValueChange={setProject}
					options={projectOptions}
				/>
				<TimeRangePicker range={range} onChange={setRange} selectorOnly />
			</div>
			<AuditLogTable events={events} />
		</SettingsSection>
	)
}
