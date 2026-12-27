import { Label } from "@/components/ui/label"
import { Switch } from "@/components/ui/switch"

type CompareToggleProps = {
	compare: boolean
	onChange: (compare: boolean) => void
}

/** Overlays the previous period on the page's time charts when on; the choice lives in the URL. */
export function CompareToggle({ compare, onChange }: CompareToggleProps) {
	return (
		<div className="flex h-8 items-center gap-2 px-1">
			<Switch
				id="game-page-compare"
				checked={compare}
				onCheckedChange={onChange}
			/>
			<Label htmlFor="game-page-compare" className="whitespace-nowrap">
				Previous period
			</Label>
		</div>
	)
}
