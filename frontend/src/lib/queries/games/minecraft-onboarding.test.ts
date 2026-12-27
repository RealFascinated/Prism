import { describe, expect, test } from "bun:test"
import { isNewMinecraftProject } from "@/lib/queries/games/minecraft-onboarding"

describe("isNewMinecraftProject", () => {
	test("is new only when every list has loaded and nothing is registered or recorded", () => {
		expect(
			isNewMinecraftProject({
				activeServers: [],
				archivedServers: [],
				eventNames: [],
			})
		).toBe(true)
		expect(
			isNewMinecraftProject({
				activeServers: undefined,
				archivedServers: [],
				eventNames: [],
			})
		).toBe(false)
		expect(
			isNewMinecraftProject({
				activeServers: [],
				archivedServers: [{}],
				eventNames: [],
			})
		).toBe(false)
		expect(
			isNewMinecraftProject({
				activeServers: [],
				archivedServers: [],
				eventNames: [{ name: "player_join" }],
			})
		).toBe(false)
	})
})
