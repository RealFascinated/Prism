import { describe, expect, test } from "bun:test"
import { formatGroupValue } from "@/lib/display"
import { resolveDimensionLabel } from "@/lib/dimension-labels"
import type { MinecraftServer } from "@/lib/queries/servers"
import { buildServerRows } from "@/lib/queries/server-analytics"
import { serverRowLabel, setServerLabels } from "./server-labels"

const lobbyId = "01890a5d-ac96-774b-bcce-b302099a8057"
const archivedId = "01890a5d-ac96-774b-bcce-b302099a8058"
const secondLobbyId = "01890a5d-ac96-774b-bcce-b302099a9999"

const registeredFields: Omit<MinecraftServer, "id" | "name" | "software"> = {
	plugin_version: "1.2.0",
	first_seen: "2026-01-01T00:00:00Z",
	last_seen: "2026-12-17T11:00:00Z",
	revision: 1,
	deletion_state: "ACTIVE",
	completed_units: 0,
	total_units: 0,
}

describe("minecraft server labels", () => {
	test("regression: registered rows keep their names before client labels load", () => {
		setServerLabels([])
		const [row] = buildServerRows(
			[{ ...registeredFields, id: lobbyId, name: "lobby", software: "paper" }],
			Date.parse(registeredFields.last_seen),
			{ latest: {}, series: {} }
		)
		expect(serverRowLabel(row).name).toBe("lobby")
	})

	test("names a registered server with its software and short ID", () => {
		setServerLabels([
			{ ...registeredFields, id: lobbyId, name: "lobby", software: "paper" },
		])
		expect(resolveDimensionLabel("server", lobbyId)).toEqual({
			name: "lobby",
			detail: "paper · 099a8057",
		})
	})

	test("marks archived servers", () => {
		setServerLabels([
			{
				...registeredFields,
				id: archivedId,
				name: "old",
				software: "folia",
				archived_at: "2026-01-01T00:00:00Z",
			},
		])
		expect(resolveDimensionLabel("server", archivedId)?.note).toBe("Archived")
	})

	test("an unknown server is unresolved and shown by its short ID, other keys keep the raw value", () => {
		setServerLabels([])
		expect(resolveDimensionLabel("server", lobbyId)).toMatchObject({
			name: "Unknown server",
			unresolved: true,
		})
		expect(formatGroupValue(lobbyId, undefined, "server")).toBe(
			"Unknown server (099a8057)"
		)
		expect(formatGroupValue(lobbyId, undefined, "region")).toBe(lobbyId)
	})

	test("the unknown-server key is named Unknown server with no short ID", () => {
		setServerLabels([])
		expect(resolveDimensionLabel("server", "unknown-server")).toEqual({
			name: "Unknown server",
			unresolved: true,
		})
		expect(formatGroupValue("unknown-server", undefined, "server")).toBe(
			"Unknown server"
		)
	})

	test("tells same-named servers apart by software and short ID", () => {
		setServerLabels([
			{ ...registeredFields, id: lobbyId, name: "lobby", software: "paper" },
			{
				...registeredFields,
				id: secondLobbyId,
				name: "lobby",
				software: "folia",
			},
		])
		expect(formatGroupValue(lobbyId, undefined, "server")).toBe(
			"lobby (paper · 099a8057)"
		)
		expect(formatGroupValue(secondLobbyId, undefined, "server")).toBe(
			"lobby (folia · 099a9999)"
		)
	})
})

describe("deleted minecraft servers", () => {
	test("a tombstoned server is named as a deleted server, while it keeps its name", () => {
		setServerLabels([
			{
				...registeredFields,
				id: lobbyId,
				name: "lobby",
				software: "paper",
				deletion_state: "DELETED",
				completed_units: 12,
				total_units: 12,
				deleted_at: "2026-12-17T10:00:00Z",
			},
		])
		expect(resolveDimensionLabel("server", lobbyId)?.name).toBe(
			"Deleted server (lobby)"
		)
	})
})
