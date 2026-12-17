import { describe, expect, test } from "bun:test"
import type { GameAnalyticsResponse } from "./game-analytics"
import {
	buildServerRows,
	buildUnlinkedRows,
	countOptions,
	latestByServer,
	scopeRowsToServer,
	serverMetric,
	serverStaleMilliseconds,
	serverStatus,
	seriesByServer,
} from "./server-analytics"
import type { MinecraftServer } from "./servers"

const now = Date.UTC(2026, 11, 17, 12)
const paperId = "01890a5d-ac96-774b-bcce-b302099a8057"
const foliaId = "01890a5d-ac96-774b-bcce-b302099a8058"
const proxyId = "01890a5d-ac96-774b-bcce-b302099a8059"
const archivedId = "01890a5d-ac96-774b-bcce-b302099a8060"

function server(
	overrides: Partial<MinecraftServer> & { id: string }
): MinecraftServer {
	return {
		name: "lobby",
		software: "paper",
		last_seen: new Date(now).toISOString(),
		revision: 1,
		...overrides,
	}
}

const emptyTelemetry = { latest: {}, series: {} }

describe("answer readers", () => {
	const latestResponse = {
		from: "2026-12-10T00:00:00Z",
		to: "2026-12-17T00:00:00Z",
		elapsed_ms: 1,
		rows: [
			[paperId, 19.9],
			[foliaId, null],
		],
		truncated: false,
	} as GameAnalyticsResponse

	test("keeps a server with no value as null, never zero", () => {
		const latest = latestByServer(latestResponse)
		expect(latest.get(paperId)).toBe(19.9)
		expect(latest.get(foliaId)).toBeNull()
		expect(latest.has(proxyId)).toBe(false)
	})

	test("reads each server's own series", () => {
		const series = seriesByServer({
			...latestResponse,
			series: [
				{ group: { server: paperId }, values: [19.9, Number.NaN] },
				{ group: { server: foliaId }, values: [19.1, 19.2] },
			],
		})
		expect(series.get(paperId)).toEqual([19.9, null])
		expect(series.get(foliaId)).toEqual([19.1, 19.2])
	})
})

describe("serverStatus", () => {
	test.each<[string, MinecraftServer, ReturnType<typeof serverStatus>]>([
		[
			"is reporting within the stale window",
			server({
				id: paperId,
				last_seen: new Date(now - serverStaleMilliseconds + 1000).toISOString(),
			}),
			"reporting",
		],
		[
			"is stale after two missed registrations",
			server({
				id: paperId,
				last_seen: new Date(now - serverStaleMilliseconds - 1000).toISOString(),
			}),
			"stale",
		],
		[
			"is stale when it has never reported a last seen time",
			server({ id: paperId, last_seen: undefined }),
			"stale",
		],
	])("%s", (_name, serverRow, expected) => {
		expect(serverStatus(serverRow, now)).toBe(expected)
	})

	test("is archived whatever it last sent", () => {
		const archived = server({
			id: archivedId,
			archived_at: "2026-12-01T00:00:00Z",
		})
		expect(serverStatus(archived, now)).toBe("archived")
	})
})

describe("buildServerRows", () => {
	test("two servers sharing a name stay separate by UUID, and a rename keeps the UUID that telemetry is keyed by", () => {
		const rows = buildServerRows(
			[
				server({ id: paperId, name: "lobby" }),
				server({ id: foliaId, name: "lobby", software: "folia" }),
			],
			now,
			emptyTelemetry
		)
		expect(rows.map((row) => row.id)).toEqual([paperId, foliaId])

		const telemetry = {
			latest: { [serverMetric.tps]: new Map([[paperId, 19.9]]) },
			series: {},
		}
		const [renamed] = buildServerRows(
			[server({ id: paperId, name: "renamed" })],
			now,
			telemetry
		)
		expect(renamed.id).toBe(paperId)
		expect(renamed.name).toBe("renamed")
		expect(renamed.tickValue).toBe(19.9)
	})

	test("a server with no telemetry in the range shows unknown figures, not zero", () => {
		const [row] = buildServerRows(
			[server({ id: paperId })],
			now,
			emptyTelemetry
		)
		expect(row.tickValue).toBeNull()
		expect(row.msptValue).toBeNull()
		expect(row.tickSeries).toEqual([])
	})

	test("Folia reads its region gauge and a proxy reads none", () => {
		const telemetry = {
			latest: {
				[serverMetric.regionTpsMin]: new Map([[foliaId, 18.5]]),
				[serverMetric.tps]: new Map([[proxyId, 20]]),
			},
			series: {},
		}
		const rows = buildServerRows(
			[
				server({ id: foliaId, software: "folia" }),
				server({ id: proxyId, software: "velocity" }),
			],
			now,
			telemetry
		)
		expect(rows[0]).toMatchObject({
			tickMetric: serverMetric.regionTpsMin,
			tickValue: 18.5,
		})
		expect(rows[1]).toMatchObject({
			tickMetric: undefined,
			tickValue: null,
			msptValue: null,
		})
	})
})

describe("scopeRowsToServer and filter options", () => {
	const rows = buildServerRows(
		[
			server({ id: paperId, name: "lobby" }),
			server({ id: foliaId, name: "lobby", software: "folia" }),
			server({
				id: archivedId,
				name: "old",
				archived_at: "2026-12-01T00:00:00Z",
			}),
		],
		now,
		emptyTelemetry
	)

	test("a server filter keeps only that server's row, and no server filter keeps every row", () => {
		expect(scopeRowsToServer(rows, foliaId).map((row) => row.id)).toEqual([
			foliaId,
		])
		expect(scopeRowsToServer(rows, undefined)).toHaveLength(3)
	})

	test("archived servers are their own status with a count", () => {
		const statuses = countOptions(
			rows,
			(row) => row.status,
			(status) => status
		)
		expect(statuses).toContainEqual({
			value: "archived",
			label: "archived",
			count: 1,
		})
		expect(statuses).toContainEqual({
			value: "reporting",
			label: "reporting",
			count: 2,
		})
	})
})

describe("proxy links", () => {
	test("a linked backend names its proxy and the name the proxy knows it by", () => {
		const rows = buildServerRows(
			[
				server({ id: proxyId, name: "edge", software: "velocity" }),
				server({
					id: paperId,
					name: "lobby",
					proxy_id: proxyId,
					proxy_backend: "lobby-1",
				}),
			],
			now,
			emptyTelemetry
		)
		expect(rows.find((row) => row.id === paperId)?.proxyLink).toEqual({
			proxyName: "edge",
			backendName: "lobby-1",
		})
	})

	test("a proxy that is not registered shows its ID, and an unlinked server has no proxy link", () => {
		const [unregistered] = buildServerRows(
			[server({ id: paperId, proxy_id: proxyId })],
			now,
			emptyTelemetry
		)
		expect(unregistered.proxyLink).toEqual({
			proxyName: proxyId,
			backendName: null,
		})

		const [unlinked] = buildServerRows(
			[server({ id: paperId })],
			now,
			emptyTelemetry
		)
		expect(unlinked.proxyLink).toBeNull()
	})
})

describe("buildUnlinkedRows", () => {
	test("one unlinked row per backend, with no server and no telemetry", () => {
		const rows = buildUnlinkedRows(["lobby-2", "survival"])
		expect(rows).toHaveLength(2)
		expect(rows[0]).toMatchObject({
			id: "unlinked:lobby-2",
			name: "lobby-2",
			server: undefined,
			status: "unlinked",
			proxyLink: null,
			tickMetric: undefined,
			tickValue: null,
			tickSeries: [],
		})
	})

	test("unlinked rows count under their own status and leave the server filter", () => {
		const rows = [
			...buildServerRows([server({ id: paperId })], now, emptyTelemetry),
			...buildUnlinkedRows(["lobby-2"]),
		]
		expect(scopeRowsToServer(rows, paperId).map((row) => row.id)).toEqual([
			paperId,
		])
		expect(
			countOptions(
				rows,
				(row) => row.status,
				(status) => status
			)
		).toContainEqual({ value: "unlinked", label: "unlinked", count: 1 })
	})
})
