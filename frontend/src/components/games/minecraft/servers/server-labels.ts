import {
	type DimensionLabel,
	registerDimensionLabelResolver,
} from "@/lib/panels/dimension-labels"
import {
	deletedServerName,
	isDeletedServer,
} from "@/lib/queries/servers/server-deletion"
import type { ServerRow } from "@/lib/queries/servers/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers/servers"

const serverDimension = "server"

/**
 * The partition key of visits whose proxy backend name resolves to no server. Must match the backend's
 * `MinecraftSessionTopology.UNKNOWN_SERVER_PARTITION`; it is not a UUID, so it is never looked up as one.
 */
const unknownServerKey = "unknown-server"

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

/** The last eight characters of a server ID, which tell apart servers that share a name. */
export function shortId(id: string) {
	return id.slice(-8)
}

function serverLabel(value: string): DimensionLabel {
	if (value === unknownServerKey) {
		return { name: "Unknown server", unresolved: true }
	}
	const server = serversById.get(value)
	if (!server) {
		return { name: "Unknown server", detail: shortId(value), unresolved: true }
	}
	return registeredServerLabel(server, value)
}

function registeredServerLabel(
	server: MinecraftServer,
	id: string
): DimensionLabel {
	const detail = [server.software, shortId(id)].filter(Boolean).join(" · ")
	if (isDeletedServer(server)) {
		return { name: deletedServerName(server.name), detail }
	}
	return {
		name: server.name,
		detail,
		note: server.archived_at ? "Archived" : undefined,
	}
}

/**
 * The label of one Servers page row.
 *
 * @param row the row to label
 */
export function serverRowLabel(row: ServerRow): DimensionLabel {
	return registeredServerLabel(row.server, row.id)
}

registerDimensionLabelResolver(serverDimension, serverLabel)
