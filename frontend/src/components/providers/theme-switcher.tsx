import { MonitorIcon, MoonIcon, SunIcon } from "lucide-react"
import { Button } from "@/components/ui/button"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuRadioGroup,
	DropdownMenuRadioItem,
	DropdownMenuSub,
	DropdownMenuSubContent,
	DropdownMenuSubTrigger,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import { useTheme } from "@/components/providers/theme-provider"
import { isTheme } from "@/lib/theme"

export function ThemeSwitcher() {
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={<Button variant="outline" size="icon" />}
				aria-label="Change theme"
			>
				<SunIcon className="dark:hidden" />
				<MoonIcon className="hidden dark:block" />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end" className="w-auto min-w-36">
				<ThemeOptions />
			</DropdownMenuContent>
		</DropdownMenu>
	)
}

function ThemeOptions() {
	const { theme, setTheme } = useTheme()

	return (
		<DropdownMenuRadioGroup
			value={theme}
			onValueChange={(value) => {
				if (isTheme(value)) {
					setTheme(value)
				}
			}}
		>
			<DropdownMenuRadioItem value="light">
				<SunIcon />
				Light
			</DropdownMenuRadioItem>
			<DropdownMenuRadioItem value="dark">
				<MoonIcon />
				Dark
			</DropdownMenuRadioItem>
			<DropdownMenuRadioItem value="system">
				<MonitorIcon />
				System
			</DropdownMenuRadioItem>
		</DropdownMenuRadioGroup>
	)
}

/** The theme choice as a submenu, for use inside another dropdown. */
export function ThemeSubmenu() {
	return (
		<DropdownMenuSub>
			<DropdownMenuSubTrigger>
				<SunIcon className="dark:hidden" />
				<MoonIcon className="hidden dark:block" />
				Theme
			</DropdownMenuSubTrigger>
			<DropdownMenuSubContent className="min-w-36">
				<ThemeOptions />
			</DropdownMenuSubContent>
		</DropdownMenuSub>
	)
}
