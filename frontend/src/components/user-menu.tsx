import { useMutation, useQueryClient } from "@tanstack/react-query"
import { Link, useRouter } from "@tanstack/react-router"
import {
	ChevronsUpDownIcon,
	KeyRoundIcon,
	LogOutIcon,
	ShieldCheckIcon,
} from "lucide-react"
import { ThemeSubmenu } from "@/components/theme-switcher"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuGroup,
	DropdownMenuLabel,
	DropdownMenuSeparator,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import {
	SidebarMenu,
	SidebarMenuButton,
	SidebarMenuItem,
	useSidebar,
} from "@/components/ui/sidebar"
import { api } from "@/lib/api"
import { toApiError } from "@/lib/api-error"
import { queryKeys } from "@/lib/queries/keys"

type UserMenuProps = { displayName: string; email: string }

export function UserMenu({ displayName, email }: UserMenuProps) {
	const router = useRouter()
	const queryClient = useQueryClient()
	const { isMobile } = useSidebar()

	const logout = useMutation({
		mutationFn: async () => {
			const { error, response } = await api.POST("/api/v1/auth/logout")
			if (!response.ok) {
				throw toApiError(error, response)
			}
		},
		onSuccess: async () => {
			queryClient.setQueryData(queryKeys.currentUser(), null)
			await router.navigate({ to: "/login" })
			queryClient.clear()
		},
	})

	return (
		<SidebarMenu>
			<SidebarMenuItem>
				<DropdownMenu>
					<DropdownMenuTrigger
						render={
							<SidebarMenuButton
								size="lg"
								tooltip={displayName}
								className="data-popup-open:bg-sidebar-accent"
							/>
						}
					>
						<span className="flex size-6 shrink-0 items-center justify-center rounded-md bg-sidebar-accent text-[10px] font-semibold text-sidebar-accent-foreground">
							{displayName.slice(0, 2).toUpperCase()}
						</span>
						<span className="flex min-w-0 flex-1 flex-col leading-tight">
							<span className="truncate text-[13px] font-medium">
								{displayName}
							</span>
							<span className="truncate text-[11px] text-muted-foreground">
								{email}
							</span>
						</span>
						<ChevronsUpDownIcon className="text-muted-foreground" />
					</DropdownMenuTrigger>
					<DropdownMenuContent
						align="end"
						side={isMobile ? "top" : "right"}
						className="min-w-56"
					>
						<DropdownMenuGroup>
							<DropdownMenuLabel className="flex flex-col">
								<span className="font-medium text-foreground">
									{displayName}
								</span>
								<span>{email}</span>
							</DropdownMenuLabel>
						</DropdownMenuGroup>
						<DropdownMenuSeparator />
						<DropdownMenuItem render={<Link to="/account" />}>
							<ShieldCheckIcon />
							Security
						</DropdownMenuItem>
						<DropdownMenuItem render={<Link to="/access-tokens" />}>
							<KeyRoundIcon />
							Access tokens
						</DropdownMenuItem>
						<ThemeSubmenu />
						<DropdownMenuSeparator />
						<DropdownMenuItem
							disabled={logout.isPending}
							onClick={() => logout.mutate()}
						>
							<LogOutIcon />
							{logout.isPending ? "Logging out…" : "Log out"}
						</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
			</SidebarMenuItem>
		</SidebarMenu>
	)
}
