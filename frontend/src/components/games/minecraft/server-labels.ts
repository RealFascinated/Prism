import {
	type DimensionLabel,
	registerDimensionLabelResolver,
} from "@/lib/dimension-labels"
import {
	deletedServerName,
	isDeletedServer,
} from "@/lib/queries/server-deletion"
import type { MinecraftServer } from "@/lib/queries/servers"

const serverDimension = "server"

let serversById = new Map<string, MinecraftServer>()

/**
 * Replaces the servers the `server` dimension resolves against. Call it with the project's active and archived servers
 * whenever they load, so every server label names a server the project still has.
 *
 * @param servers the project's servers
 */
export function setServerLabels(servers: MinecraftServer[]) {
	serversById = new Map(
		servers.flatMap((server) =>
			server.id ? [[server.id, server] as const] : []
		)
	)
}

function shortId(id: string) {
	return id.slice(-8)
}

function serverLabel(value: string): DimensionLabel {
	const server = serversById.get(value)
	if (!server) {
		return { name: "Unknown server", detail: shortId(value), unresolved: true }
	}
	const detail = [server.software, shortId(value)].filter(Boolean).join(" · ")
	if (isDeletedServer(server)) {
		return { name: deletedServerName(server.name ?? shortId(value)), detail }
	}
	return {
		name: server.name ?? shortId(value),
		detail,
		note: server.archived_at ? "Archived" : undefined,
	}
}

registerDimensionLabelResolver(serverDimension, serverLabel)
