import { describe, expect, test } from "bun:test"
import type { GameAnalyticsResponse } from "@/lib/queries/games/game-analytics"
import {
	buildServerRows,
	countOptions,
	currentProxyCounts,
	hasBackendTelemetry,
	latestByServer,
	proxyLinkText,
	reportingServerCount,
	scopeRowsToServer,
	dailyServerEventTemplate,
	serverOnlineCounts,
	serverGauge,
	serverGaugeSeriesTemplate,
	serverMetric,
	serverStaleMilliseconds,
	serverStatus,
	serverTelemetryRequest,
	seriesByServer,
	showsVisitNotice,
} from "@/lib/queries/servers/server-analytics"
import type { MinecraftServer } from "@/lib/queries/servers/servers"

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
		plugin_version: "1.2.0",
		first_seen: "2026-01-01T00:00:00Z",
		last_seen: new Date(now).toISOString(),
		revision: 1,
		deletion_state: "ACTIVE",
		completed_units: 0,
		total_units: 0,
		...overrides,
	}
}

const emptyTelemetry = { latest: {}, series: {} }

describe("answer readers", () => {
	test("regression: the latest-value request asks for a table, not a series of buckets", () => {
		const request = serverTelemetryRequest(
			serverMetric.tps,
			{
				from: new Date("2026-12-10T00:00:00Z"),
				to: new Date("2026-12-17T00:00:00Z"),
			},
			"latest"
		)

		expect(request.interval).toBeUndefined()
		expect(request.metrics).toEqual([{ key: "value", aggregation: "latest" }])
	})

	test("the MSPT histogram is read as its average over the range and per bucket", () => {
		const instants = {
			from: new Date("2026-12-10T00:00:00Z"),
			to: new Date("2026-12-17T00:00:00Z"),
		}

		expect(
			serverTelemetryRequest(serverMetric.mspt, instants, "latest").metrics
		).toEqual([{ key: "value", aggregation: "avg" }])
		expect(
			serverTelemetryRequest(serverMetric.mspt, instants, "series").aggregation
		).toBe("avg")
	})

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

	test("regression: proxy rows show reported zero and leave missing reports unknown", () => {
		const servers = [
			server({ id: proxyId, software: "velocity" }),
			server({ id: archivedId, software: "bungeecord" }),
		]
		const counts = serverOnlineCounts(
			servers,
			undefined,
			new Map([[proxyId, 0]])
		)

		expect(counts.get(proxyId)).toBe(0)
		expect(counts.get(archivedId)).toBeNull()
	})

	test.each<[string, object, number | undefined]>([
		["a complete answer", { status: "ok", truncated: false }, 0],
		["a capped answer", { status: "ok", truncated: true }, undefined],
		["an answer still building", { status: "building" }, undefined],
	])(
		"regression: a backend left out of %s for the servers list",
		(_name, presence, expected) => {
			const counts = serverOnlineCounts(
				[server({ id: paperId })],
				{ ...latestResponse, presence } as GameAnalyticsResponse,
				undefined
			)

			expect(counts.get(paperId)).toBe(expected)
		}
	)

	const minute = (index: number) => Date.UTC(2026, 11, 10, 12, index) / 1000

	test.each<[string, number[], number, number | undefined]>([
		["a proxy killed four minutes ago", [0, 1, 2, 3], 7, undefined],
		["a proxy between five-minute reports", [0, 5, 10], 19, 8],
		["a five-minute reporter that stopped", [0, 5, 10], 26, undefined],
		["a proxy with a single report so far", [0], 12, 8],
	])(
		"regression: the current count of %s",
		(_name, reportMinutes, nowMinute, expected) => {
			const minutes = Array.from({ length: nowMinute }, (_, index) => index)
			const counts = currentProxyCounts({
				...latestResponse,
				to: new Date(minute(nowMinute) * 1000).toISOString(),
				timestamps: minutes.map(minute),
				series: [
					{
						group: { server: proxyId },
						values: minutes.map((index) =>
							reportMinutes.includes(index) ? 8 : Number.NaN
						),
					},
				],
			})

			expect(counts.get(proxyId)).toBe(expected)
		}
	)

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
			kind: "linked",
			proxyName: "edge",
			backendName: "lobby-1",
		})
		const linked = rows.find((row) => row.id === paperId)?.proxyLink
		expect(linked && proxyLinkText(linked)).toBe("edge (lobby-1)")
	})

	test("a proxy that is not registered is unknown without its ID, and an unlinked server is not linked", () => {
		const [unregistered] = buildServerRows(
			[server({ id: paperId, proxy_id: proxyId, proxy_backend: "lobby" })],
			now,
			emptyTelemetry
		)
		expect(unregistered.proxyLink).toEqual({
			kind: "unknown",
			backendName: "lobby",
		})
		expect(proxyLinkText(unregistered.proxyLink)).toBe("Unknown proxy (lobby)")
		expect(proxyLinkText(unregistered.proxyLink)).not.toContain(proxyId)

		const [unlinked] = buildServerRows(
			[server({ id: paperId })],
			now,
			emptyTelemetry
		)
		expect(unlinked.proxyLink).toEqual({ kind: "unlinked" })
		expect(proxyLinkText(unlinked.proxyLink)).toBe("Not linked")
	})

	test("a proxy server has no proxy link, even when its proxy_id is set", () => {
		const [proxy] = buildServerRows(
			[server({ id: proxyId, software: "velocity", proxy_id: paperId })],
			now,
			emptyTelemetry
		)
		expect(proxy.proxyLink).toEqual({ kind: "notApplicable" })
		expect(proxyLinkText(proxy.proxyLink)).toBe("–")
	})
})

describe("server detail queries", () => {
	test("server time series and event counts keep their server filter and grouping", () => {
		const gauge = serverGaugeSeriesTemplate(
			paperId,
			serverGauge.worldChunks,
			"latest",
			"world"
		)
		expect(gauge.filters).toEqual([
			{ property: "server", op: "eq", value: paperId },
		])
		expect(gauge.group_by).toEqual(["world"])
		const death = dailyServerEventTemplate(paperId, "player.death")
		expect(death.filters).toEqual([
			{ property: "server", op: "eq", value: paperId },
		])
		// regression: the Paper plugin names the cause damage_type
		expect(death.group_by).toEqual(["damage_type"])
	})

	test("a proxy has no backend telemetry; Paper and Folia do", () => {
		expect(hasBackendTelemetry("velocity")).toBe(false)
		expect(hasBackendTelemetry("bungeecord")).toBe(false)
		expect(hasBackendTelemetry(undefined)).toBe(false)
		expect(hasBackendTelemetry("folia")).toBe(true)
	})
})

describe("visit notice", () => {
	test("shows only when no proxy heartbeat exists and more than one server reported", () => {
		expect(showsVisitNotice(0, 2)).toBe(true)
	})

	test.each<[string, number | null, number | null]>([
		["a proxy heartbeat exists in the range", 3, 2],
		["one server reported", 0, 1],
		["the heartbeat count is still loading", null, 2],
		["the reporting count is still loading", 0, null],
	])("is hidden when %s", (_name, heartbeats, reporting) => {
		expect(showsVisitNotice(heartbeats, reporting)).toBe(false)
	})

	test("counts only servers with a positive value, never a null or zero reading", () => {
		const response = {
			rows: [
				[paperId, 4],
				[foliaId, 0],
				[proxyId, null],
				[archivedId, 1],
			],
		} as unknown as GameAnalyticsResponse
		expect(reportingServerCount(response)).toBe(2)
	})
})
