import { ChevronDownIcon, RefreshCwIcon } from "lucide-react"
import { Hint } from "@/components/shared/hint"
import { Button } from "@/components/ui/button"
import { ButtonGroup } from "@/components/ui/button-group"
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuRadioGroup,
	DropdownMenuRadioItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu"
import { refreshLabel } from "@/lib/dashboard/dashboards"
import { cn } from "cn"

type RefreshControlProps = {
	interval: string
	choices: string[]
	loading: boolean
	onRefresh: () => void
	onIntervalChange: (interval: string) => void
}

/** Split control: refresh now, plus a menu to pick the auto-refresh interval. */
export function RefreshControl({
	interval,
	choices,
	loading,
	onRefresh,
	onIntervalChange,
}: RefreshControlProps) {
	return (
		<ButtonGroup>
			<Button
				variant="outline"
				aria-label="Refresh now"
				className="gap-1.5 px-2.5 max-md:min-w-10"
				onClick={onRefresh}
			>
				<RefreshCwIcon className={cn(loading && "animate-spin")} />
				<span className="max-lg:hidden">Refresh</span>
			</Button>
			<DropdownMenu>
				<Hint content="Auto refresh">
					<DropdownMenuTrigger
						render={
							<Button
								variant="outline"
								aria-label={`Auto refresh: ${refreshLabel(interval)}`}
								className="gap-1 px-2"
							/>
						}
					>
						<span className="num">{refreshLabel(interval)}</span>
						<ChevronDownIcon className="text-muted-foreground" />
					</DropdownMenuTrigger>
				</Hint>
				<DropdownMenuContent align="end">
					<DropdownMenuRadioGroup
						value={interval}
						onValueChange={onIntervalChange}
					>
						{choices.map((choice) => (
							<DropdownMenuRadioItem key={choice} value={choice}>
								{refreshLabel(choice)}
							</DropdownMenuRadioItem>
						))}
					</DropdownMenuRadioGroup>
				</DropdownMenuContent>
			</DropdownMenu>
		</ButtonGroup>
	)
}
