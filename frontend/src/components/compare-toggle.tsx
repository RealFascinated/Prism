import { Label } from "@/components/ui/label"
import { Switch } from "@/components/ui/switch"

type CompareToggleProps = {
	compare: boolean
	onChange: (compare: boolean) => void
}

/** Overlays the previous period on the page's time charts when on; the choice lives in the URL. */
export function CompareToggle({ compare, onChange }: CompareToggleProps) {
	return (
		<div className="flex items-center gap-2">
			<Switch
				id="game-page-compare"
				checked={compare}
				onCheckedChange={onChange}
			/>
			<Label htmlFor="game-page-compare">Compare to previous period</Label>
		</div>
	)
}
