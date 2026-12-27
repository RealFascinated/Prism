import { Network, Server } from "lucide-react"
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select"
import type { MinecraftServer } from "@/lib/queries/servers/servers"
import { shortId } from "@/components/games/minecraft/servers/server-labels"

/** The server choice that clears the server filter. */
export const allServers = "all"

/**
 * The labels of the servers by ID, without the "All servers" entry. Two servers that share a name
 * are told apart by the start of their ID.
 *
 * @param servers the servers to label
 */
export function namedServerOptionsOf(
	servers: readonly MinecraftServer[]
): Record<string, string> {
	const nameCounts = new Map<string, number>()
	for (const server of servers) {
		const name = server.name
		nameCounts.set(name, (nameCounts.get(name) ?? 0) + 1)
	}
	const options: Record<string, string> = {}
	for (const server of servers) {
		const name = server.name
		const shared = (nameCounts.get(name) ?? 0) > 1
		options[server.id] = shared ? `${name} (${shortId(server.id)})` : name
	}
	return options
}

/**
 * The server filter options: every active and archived server, by name. Two servers that share a
 * name are told apart by the start of their ID.
 *
 * @param servers the project's active and archived servers
 */
export function serverOptionsOf(
	servers: readonly MinecraftServer[]
): Record<string, string> {
	return { [allServers]: "All servers", ...namedServerOptionsOf(servers) }
}

export function ServerSelect({
	id,
	serverId,
	options,
	onChange,
}: {
	id: string
	serverId: string | undefined
	options: Record<string, string>
	onChange: (server: string | undefined) => void
}) {
	const SelectedIcon = serverId ? Server : Network
	return (
		<Select
			value={serverId ?? allServers}
			onValueChange={(value) => {
				if (value !== null) {
					onChange(value === allServers ? undefined : value)
				}
			}}
		>
			<SelectTrigger
				id={id}
				aria-label="Server"
				className="max-w-56 min-w-36 gap-2"
			>
				<SelectedIcon aria-hidden className="size-3.5 text-muted-foreground" />
				<SelectValue className="min-w-0">
					{(value: string) => (
						<span className="truncate">{options[value]}</span>
					)}
				</SelectValue>
			</SelectTrigger>
			<SelectContent
				align="start"
				alignItemWithTrigger={false}
				sideOffset={6}
				className="min-w-[max(13rem,var(--anchor-width))] p-1"
			>
				{Object.entries(options).map(([value, label]) => {
					const Icon = value === allServers ? Network : Server
					return (
						<SelectItem
							key={value}
							value={value}
							className="min-h-8 text-[13px] data-selected:bg-accent data-selected:font-medium"
						>
							<Icon aria-hidden className="size-3.5 text-muted-foreground" />
							<span className="max-w-[min(18rem,50vw)] truncate" title={label}>
								{label}
							</span>
						</SelectItem>
					)
				})}
			</SelectContent>
		</Select>
	)
}
