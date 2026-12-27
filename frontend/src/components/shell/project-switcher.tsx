import { Combobox as ComboboxPrimitive } from "@base-ui/react"
import { useQueries } from "@tanstack/react-query"
import { Link } from "@tanstack/react-router"
import {
	Building2Icon,
	ChevronsUpDownIcon,
	PlusIcon,
	SettingsIcon,
} from "lucide-react"
import { useState } from "react"
import { CreateOrgDialog } from "@/components/shell/create-org-dialog"
import { CreateProjectDialog } from "@/components/shell/create-project-dialog"
import { ProjectIcon } from "@/components/project/project-icon"
import { Button } from "@/components/ui/button"
import {
	Combobox,
	ComboboxCollection,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxGroup,
	ComboboxInput,
	ComboboxItem,
	ComboboxLabel,
	ComboboxList,
} from "@/components/ui/combobox"
import {
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
} from "@/components/ui/sidebar"
import type { Project } from "@/lib/project/entities"
import { useSelectedProject } from "@/lib/project/selected-project"
import { projectsQuery } from "@/lib/queries/workspace/orgs"

type Org = ReturnType<typeof useSelectedProject>["orgs"][number]

/** A row of the list: a project, or the organisation itself when it has none. */
type SwitcherEntry = { id: string; org: Org; project?: Project }

type SwitcherGroup = { org: Org; items: SwitcherEntry[] }

function entryName(entry: SwitcherEntry) {
	return entry.project?.name ?? entry.org.name
}

export function ProjectSwitcher() {
	const { org, orgs, project, orgSlug } = useSelectedProject()
	const { contains } = ComboboxPrimitive.useFilter()
	const [open, setOpen] = useState(false)
	const [createProjectOpen, setCreateProjectOpen] = useState(false)
	const [createOrgOpen, setCreateOrgOpen] = useState(false)

	const orderedOrgs = [...orgs].sort(
		(first, second) =>
			Number(second.slug === orgSlug) - Number(first.slug === orgSlug)
	)
	const projectLists = useQueries({
		queries: orderedOrgs.map((candidate) => ({
			...projectsQuery(candidate.id),
			enabled: open,
		})),
	})
	const groups: SwitcherGroup[] = orderedOrgs.map((candidate, i) => {
		const { data, isPending } = projectLists[i]
		let items: SwitcherEntry[] = []
		if (data?.length) {
			items = data.map((listed) => ({
				id: listed.id,
				org: candidate,
				project: listed,
			}))
		} else if (!isPending) {
			items = [{ id: candidate.id, org: candidate }]
		}
		return { org: candidate, items }
	})

	const title = project?.name ?? org?.name ?? "Select organisation"
	const subtitle = project ? org?.name : undefined
	const selected: SwitcherEntry | null =
		project && org ? { id: project.id, org, project } : null

	return (
		<>
			<SidebarMenu>
				<SidebarMenuItem>
					<Combobox
						items={groups}
						value={selected}
						open={open}
						onOpenChange={setOpen}
						autoHighlight
						itemToStringLabel={entryName}
						isItemEqualToValue={(entry: SwitcherEntry, value: SwitcherEntry) =>
							entry.id === value.id
						}
						filter={(entry: SwitcherEntry, query: string) =>
							contains(`${entryName(entry)} ${entry.org.name}`, query)
						}
					>
						<ComboboxPrimitive.Trigger
							render={
								<SidebarMenuButton
									size="lg"
									tooltip={title}
									className="data-popup-open:bg-sidebar-accent"
								/>
							}
						>
							{project ? (
								<ProjectIcon project={project} />
							) : (
								<span className="flex size-7 shrink-0 items-center justify-center rounded-md bg-muted text-[11px] font-semibold text-foreground">
									{org ? (
										org.name.trim().slice(0, 2).toUpperCase()
									) : (
										<Building2Icon aria-hidden className="size-4" />
									)}
								</span>
							)}
							<span className="flex min-w-0 flex-1 flex-col leading-tight">
								<span className="truncate text-[13px] font-semibold">
									{title}
								</span>
								{subtitle && (
									<span className="truncate text-[11px] text-muted-foreground">
										{subtitle}
									</span>
								)}
							</span>
							<ChevronsUpDownIcon className="text-muted-foreground" />
						</ComboboxPrimitive.Trigger>
						<ComboboxContent className="w-64">
							<ComboboxInput
								showTrigger={false}
								aria-label="Find project or organisation"
								placeholder="Find project or organisation…"
							/>
							<ComboboxEmpty>No matches</ComboboxEmpty>
							<ComboboxList className="max-h-[min(--spacing(96),calc(var(--available-height)---spacing(32)))]">
								{(group: SwitcherGroup) => (
									<ComboboxGroup key={group.org.id} items={group.items}>
										<div className="flex items-center justify-between">
											<ComboboxLabel className="truncate">
												{group.org.name}
											</ComboboxLabel>
											<Button
												variant="ghost"
												size="icon-xs"
												className="text-muted-foreground"
												aria-label={`${group.org.name} settings`}
												onClick={() => setOpen(false)}
												nativeButton={false}
												render={
													<Link
														to="/$orgSlug/settings"
														params={{ orgSlug: group.org.slug }}
													/>
												}
											>
												<SettingsIcon />
											</Button>
										</div>
										<ComboboxCollection>
											{(entry: SwitcherEntry) => (
												<ComboboxItem
													key={entry.id}
													value={entry}
													render={
														entry.project ? (
															<Link
																to="/$orgSlug/$projectSlug"
																params={{
																	orgSlug: entry.org.slug,
																	projectSlug: entry.project.slug,
																}}
															/>
														) : (
															<Link
																to="/$orgSlug"
																params={{ orgSlug: entry.org.slug }}
															/>
														)
													}
												>
													{entry.project ? (
														<>
															<ProjectIcon project={entry.project} size="sm" />
															<span className="truncate">
																{entry.project.name}
															</span>
														</>
													) : (
														<span className="text-muted-foreground">
															No projects yet
														</span>
													)}
												</ComboboxItem>
											)}
										</ComboboxCollection>
									</ComboboxGroup>
								)}
							</ComboboxList>
							<div className="flex flex-col border-t border-foreground/5 p-1">
								{org && (
									<Button
										variant="ghost"
										size="sm"
										className="justify-start font-normal"
										onClick={() => {
											setOpen(false)
											setCreateProjectOpen(true)
										}}
									>
										<PlusIcon />
										Create project
									</Button>
								)}
								<Button
									variant="ghost"
									size="sm"
									className="justify-start font-normal"
									onClick={() => {
										setOpen(false)
										setCreateOrgOpen(true)
									}}
								>
									<PlusIcon />
									Create organisation
								</Button>
							</div>
						</ComboboxContent>
					</Combobox>
				</SidebarMenuItem>
			</SidebarMenu>
			{org?.id && (
				<CreateProjectDialog
					orgId={org.id}
					orgSlug={org.slug}
					open={createProjectOpen}
					onOpenChange={setCreateProjectOpen}
				/>
			)}
			<CreateOrgDialog open={createOrgOpen} onOpenChange={setCreateOrgOpen} />
		</>
	)
}
