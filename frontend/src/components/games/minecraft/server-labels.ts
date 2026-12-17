import {
	type DimensionLabel,
	registerDimensionLabelResolver,
	resolveDimensionLabel,
} from "@/lib/dimension-labels"
import {
	deletedServerName,
	isDeletedServer,
} from "@/lib/queries/server-deletion"
import type { ServerRow } from "@/lib/queries/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers"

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

function shortId(id: string) {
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

/**
 * The label of one Servers page row. An unlinked proxy backend has no registered server, so the server resolver
 * cannot name it; the backend name the proxy reported is the only name it has.
 *
 * @param row the row to label
 */
export function serverRowLabel(row: ServerRow): DimensionLabel {
	if (row.server === undefined) {
		return { name: row.name }
	}
	return resolveDimensionLabel(serverDimension, row.id) ?? { name: row.name }
}

registerDimensionLabelResolver(serverDimension, serverLabel)
