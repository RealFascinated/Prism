import { useQueryClient } from "@tanstack/react-query"
import { Link, useNavigate } from "@tanstack/react-router"
import {
	Building2Icon,
	CheckIcon,
	ChevronsUpDownIcon,
	PlusIcon,
} from "lucide-react"
import { useState } from "react"
import { CreateOrgDialog } from "@/components/shell/create-org-dialog"
import { CreateProjectDialog } from "@/components/shell/create-project-dialog"
import { ProjectIcon } from "@/components/project/project-icon"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuGroup,
	DropdownMenuItem,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuSub,
	DropdownMenuSubContent,
	DropdownMenuSubTrigger,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import {
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
	useSidebar,
} from "@/components/ui/sidebar"
import { orgLandingTarget } from "@/lib/project/org-landing"
import { useSelectedProject } from "@/lib/project/selected-project"

export function ProjectSwitcher() {
	const navigate = useNavigate()
	const queryClient = useQueryClient()
	const { isMobile } = useSidebar()
	const { org, orgs, projects, project, projectSlug, orgSlug } =
		useSelectedProject()
	const [createProjectOpen, setCreateProjectOpen] = useState(false)
	const [createOrgOpen, setCreateOrgOpen] = useState(false)

	const title = project?.name ?? org?.name ?? "Select organisation"
	const subtitle = project ? org?.name : undefined

	return (
		<>
			<SidebarMenu>
				<SidebarMenuItem>
					<DropdownMenu>
						<DropdownMenuTrigger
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
						</DropdownMenuTrigger>
						<DropdownMenuContent
							align="start"
							side={isMobile ? "bottom" : "right"}
							className="min-w-56"
						>
							{org && (
								<>
									<DropdownMenuGroup>
										<DropdownMenuLabel>Projects</DropdownMenuLabel>
										{projects?.map((candidate) => (
											<DropdownMenuItem
												key={candidate.id}
												render={
													<Link
														to="/$orgSlug/$projectSlug"
														params={{
															orgSlug: org.slug,
															projectSlug: candidate.slug,
														}}
													/>
												}
											>
												<ProjectIcon project={candidate} size="sm" />
												<span className="flex-1 truncate">
													{candidate.name}
												</span>
												{candidate.slug === projectSlug && <CheckIcon />}
											</DropdownMenuItem>
										))}
										{projects?.length === 0 && (
											<DropdownMenuItem disabled>
												No projects yet
											</DropdownMenuItem>
										)}
									</DropdownMenuGroup>
									<DropdownMenuItem onClick={() => setCreateProjectOpen(true)}>
										<PlusIcon />
										Create project
									</DropdownMenuItem>
									<DropdownMenuSeparator />
								</>
							)}
							<DropdownMenuSub>
								<DropdownMenuSubTrigger>
									Switch organisation
								</DropdownMenuSubTrigger>
								<DropdownMenuSubContent className="min-w-48">
									{orgs.map((candidate) => (
										<DropdownMenuItem
											key={candidate.id}
											onClick={async () =>
												navigate(await orgLandingTarget(queryClient, candidate))
											}
										>
											<span className="flex-1 truncate">{candidate.name}</span>
											{candidate.slug === orgSlug && <CheckIcon />}
										</DropdownMenuItem>
									))}
									{orgs.length > 0 && <DropdownMenuSeparator />}
									<DropdownMenuItem onClick={() => setCreateOrgOpen(true)}>
										<PlusIcon />
										Create organisation
									</DropdownMenuItem>
								</DropdownMenuSubContent>
							</DropdownMenuSub>
						</DropdownMenuContent>
					</DropdownMenu>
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
