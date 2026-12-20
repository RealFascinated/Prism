import { useQuery } from "@tanstack/react-query"
import { useNavigate, useParams } from "@tanstack/react-router"
import { SearchIcon } from "lucide-react"
import { useState } from "react"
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
import { useDebounced } from "@/lib/registry"

type Player = components["schemas"]["PlayerSearchResult"]

export function PlayerSearch({ projectId }: { projectId: string }) {
	const navigate = useNavigate()
	const { orgSlug, projectSlug } = useParams({
		from: "/_app/$orgSlug/$projectSlug",
	})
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
					})
				}
			}}
		>
			<ComboboxInput
				className="w-full sm:w-72"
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
			<ComboboxContent>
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
							<span className="flex min-w-0 flex-col">
								<span className="truncate font-medium">{player.name}</span>
								<span className="font-mono text-[11px] break-all text-muted-foreground">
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
