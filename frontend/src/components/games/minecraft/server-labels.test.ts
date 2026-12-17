import { describe, expect, test } from "bun:test"
import { formatGroupValue } from "@/lib/display"
import { resolveDimensionLabel } from "@/lib/dimension-labels"
import { buildUnlinkedRows } from "@/lib/queries/server-analytics"
import { serverRowLabel, setServerLabels } from "./server-labels"

const lobbyId = "01890a5d-ac96-774b-bcce-b302099a8057"
const archivedId = "01890a5d-ac96-774b-bcce-b302099a8058"
const secondLobbyId = "01890a5d-ac96-774b-bcce-b302099a9999"

describe("minecraft server labels", () => {
	test("names a registered server with its software and short ID", () => {
		setServerLabels([{ id: lobbyId, name: "lobby", software: "paper" }])
		expect(resolveDimensionLabel("server", lobbyId)).toEqual({
			name: "lobby",
			detail: "paper · 099a8057",
		})
	})

	test("marks archived servers", () => {
		setServerLabels([
			{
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

	test("an unlinked proxy backend is named by its backend name, never Unknown server", () => {
		setServerLabels([])
		const [unlinked] = buildUnlinkedRows(["lobby-1"])
		expect(serverRowLabel(unlinked)).toEqual({ name: "lobby-1" })
	})

	test("tells same-named servers apart by software and short ID", () => {
		setServerLabels([
			{ id: lobbyId, name: "lobby", software: "paper" },
			{ id: secondLobbyId, name: "lobby", software: "folia" },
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
				id: lobbyId,
				name: "lobby",
				software: "paper",
				deletion_state: "DELETED",
			},
		])
		expect(resolveDimensionLabel("server", lobbyId)?.name).toBe(
			"Deleted server (lobby)"
		)
	})
})
