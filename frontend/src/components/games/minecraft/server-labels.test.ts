import { describe, expect, test } from "bun:test"
import { formatGroupValue, seriesName } from "@/lib/display"
import { resolveDimensionLabel } from "@/lib/dimension-labels"
import { setServerLabels } from "./server-labels"

const lobbyId = "01890a5d-ac96-774b-bcce-b302099a8057"
const archivedId = "01890a5d-ac96-774b-bcce-b302099a8058"
const secondLobbyId = "01890a5d-ac96-774b-bcce-b302099a9999"

describe("minecraft server labels", () => {
	test("names a registered server with its software and short ID", () => {
		setServerLabels([{ id: lobbyId, name: "lobby", software: "paper" }])
		expect(resolveDimensionLabel("server", lobbyId)).toEqual({
			name: "lobby",
			detail: "paper · 099a8057",
			note: undefined,
			unresolved: undefined,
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

	test("marks an unknown server as unresolved", () => {
		setServerLabels([])
		expect(resolveDimensionLabel("server", lobbyId)).toMatchObject({
			name: "Unknown server",
			unresolved: true,
		})
	})

	test("leaves other dimensions unnamed", () => {
		expect(resolveDimensionLabel("country", "DE")).toBeUndefined()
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

	test("names an unknown server by its short ID and keeps the raw value for other keys", () => {
		setServerLabels([])
		expect(formatGroupValue(lobbyId, undefined, "server")).toBe(
			"Unknown server (099a8057)"
		)
		expect(formatGroupValue(lobbyId, undefined, "region")).toBe(lobbyId)
	})

	test("series names use the label of each group key", () => {
		setServerLabels([{ id: lobbyId, name: "lobby", software: "paper" }])
		expect(seriesName({ server: lobbyId }, undefined, "fallback")).toBe(
			"lobby (paper · 099a8057)"
		)
	})
})
