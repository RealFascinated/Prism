import { describe, expect, test } from "bun:test"
import type { MinecraftServer } from "@/lib/queries/servers/servers"
import {
	canRetryDeletion,
	deletionStageFraction,
	deletionStageStates,
} from "@/lib/queries/servers/server-deletion"

const queuedServer: MinecraftServer = {
	id: "01890a5d-ac96-774b-bcce-b302099a8057",
	name: "lobby",
	software: "paper",
	plugin_version: "1.2.0",
	first_seen: "2026-01-01T00:00:00Z",
	last_seen: "2026-12-17T11:00:00Z",
	revision: 4,
	deletion_state: "DELETING",
	deletion_stage: "DELETING_EVENTS",
	completed_units: 3,
	total_units: 12,
}

describe("server deletion progress", () => {
	test("stages before the current one are done and later ones are pending", () => {
		expect(
			deletionStageStates(queuedServer).map((stage) => stage.status)
		).toEqual(["done", "current", "pending", "pending"])
	})

	test("a finished deletion has every stage done", () => {
		const finished: MinecraftServer = {
			...queuedServer,
			deletion_state: "DELETED",
		}
		expect(
			deletionStageStates(finished).every((stage) => stage.status === "done")
		).toBe(true)
	})

	test("progress is the share of the stage's units, and unknown without a unit count", () => {
		expect(deletionStageFraction(queuedServer)).toBe(0.25)
		expect(
			deletionStageFraction({ ...queuedServer, total_units: 0 })
		).toBeNull()
	})
})

describe("server deletion retry", () => {
	test("only a pending deletion whose job failed can be retried", () => {
		const failed = { ...queuedServer, last_error_code: "deletion_failed" }
		expect(canRetryDeletion(failed)).toBe(true)
		expect(canRetryDeletion(queuedServer)).toBe(false)
		expect(canRetryDeletion({ ...failed, deletion_state: "DELETED" })).toBe(
			false
		)
	})
})
