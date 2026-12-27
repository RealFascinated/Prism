import { PlayerHead } from "@/components/games/minecraft/players/player-head"
import { useQuery } from "@tanstack/react-query"
import { useNavigate, useParams } from "@tanstack/react-router"
import { SearchIcon } from "lucide-react"
import { useRef, useState } from "react"
import type { components } from "@/api/schema"
import {
	Combobox,
	ComboboxContent,
	ComboboxEmpty,
	ComboboxInput,
	ComboboxItem,
	ComboboxList,
} from "@/components/ui/combobox"
import { InputGroupAddon } from "@/components/ui/input-group"
import { playerSearchQuery } from "@/lib/queries/actors"
import type { TimeRange } from "@/lib/format/time-range"
import { useDebounced } from "@/lib/panels/registry"

type Player = components["schemas"]["PlayerSearchResult"]

export function PlayerSearch({
	projectId,
	range,
}: {
	projectId: string
	range: TimeRange
}) {
	const navigate = useNavigate()
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
	const anchor = useRef<HTMLDivElement>(null)
	const [input, setInput] = useState("")
	const term = input.trim()
	const query = useDebounced(term, 250)
	const ready = term.length > 0 && query === term
	const players = useQuery({
		...playerSearchQuery(projectId, query),
		enabled: ready,
	})
	return (
		<Combobox
			items={term.length > 0 ? (players.data ?? []) : []}
			filter={null}
			autoHighlight
			inputValue={input}
			onInputValueChange={setInput}
			itemToStringLabel={(player: Player) => player.name}
			itemToStringValue={(player: Player) => player.actor_id}
			onValueChange={(player) => {
				if (player) {
					void navigate({
						to: "/$orgSlug/$projectSlug/players/$actorId",
						params: { orgSlug, projectSlug, actorId: player.actor_id },
						search: range,
					})
				}
			}}
		>
			<div ref={anchor} className="w-full min-w-0 sm:w-88">
				<ComboboxInput
					className="w-full"
					aria-label="Search players by name or UUID"
					placeholder="Search players by name or UUID"
					maxLength={64}
					showTrigger={false}
					showClear={input.length > 0}
				>
					<InputGroupAddon>
						<SearchIcon aria-hidden />
					</InputGroupAddon>
				</ComboboxInput>
			</div>
			<ComboboxContent
				anchor={anchor}
				className="min-w-0 data-[chips=true]:min-w-0"
			>
				<ComboboxEmpty>
					{!term
						? "Enter a player name or UUID."
						: !ready || players.isPending
							? "Searching…"
							: players.isError
								? "Could not search players."
								: "No players found."}
				</ComboboxEmpty>
				<ComboboxList>
					{(player: Player) => (
						<ComboboxItem
							key={player.actor_id}
							value={player}
							disabled={!ready || players.isPlaceholderData}
						>
							<PlayerHead actorId={player.actor_id} />
							<span className="flex min-w-0 flex-1 flex-col">
								<span className="truncate font-medium">{player.name}</span>
								<span
									title={player.actor_id}
									className="truncate font-mono text-[11px] text-muted-foreground"
								>
									{player.actor_id}
								</span>
							</span>
						</ComboboxItem>
					)}
				</ComboboxList>
			</ComboboxContent>
		</Combobox>
	)
}
