import { GamePageToolbar } from "@/components/game-page-toolbar"
import { PageHeader } from "@/components/page-header"
import type { PackPageProps } from "@/lib/pack-pages"

/** The Players page. Its cards are added on top of this shell; the toolbar owns the page's time control. */
export function PlayersPage({ now, search, onSearchChange }: PackPageProps) {
	return (
		<div className="flex flex-col gap-4">
			<PageHeader title="Players" />
			<GamePageToolbar
				search={search}
				now={now}
				loading={false}
				onRefresh={() => undefined}
				onSearchChange={onSearchChange}
			/>
		</div>
	)
}
