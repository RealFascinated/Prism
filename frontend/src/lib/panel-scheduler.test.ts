import { describe, expect, test } from "bun:test"
import {
	createScheduler,
	panelPriority,
	staggeredInterval,
} from "./panel-scheduler"

function deferred() {
	let resolve!: () => void
	const promise = new Promise<void>((done) => {
		resolve = done
	})
	return { promise, resolve }
}

const tick = () => new Promise((resolve) => setTimeout(resolve, 0))

describe("createScheduler", () => {
	test("never runs more tasks than the concurrency", async () => {
		const scheduler = createScheduler(2)
		const gates = [deferred(), deferred(), deferred(), deferred()]
		let active = 0
		let peak = 0
		const runs = gates.map((gate) =>
			scheduler.run({ priority: () => 0 }, async () => {
				active++
				peak = Math.max(peak, active)
				await gate.promise
				active--
			})
		)
		await tick()
		expect(active).toBe(2)
		expect(scheduler.queued()).toBe(2)
		gates.forEach((gate) => gate.resolve())
		await Promise.all(runs)
		expect(peak).toBe(2)
	})

	test("starts the lowest priority first and keeps arrival order for ties", async () => {
		const scheduler = createScheduler(1)
		const started: string[] = []
		const blocker = deferred()
		const task = (name: string, priority: number) =>
			scheduler.run({ priority: () => priority }, async () => {
				started.push(name)
				if (name === "first") {
					await blocker.promise
				}
			})
		const runs = [
			task("first", 0),
			task("low", 5),
			task("urgent", 1),
			task("tie-a", 3),
			task("tie-b", 3),
		]
		await tick()
		blocker.resolve()
		await Promise.all(runs)
		expect(started).toEqual(["first", "urgent", "tie-a", "tie-b", "low"])
	})

	test("reads priorities when a slot frees up, so scrolling reorders the queue", async () => {
		const scheduler = createScheduler(1)
		const blocker = deferred()
		const started: string[] = []
		const priorities: Record<string, number> = { a: 1, b: 2 }
		const run = (name: string) =>
			scheduler.run({ priority: () => priorities[name] }, async () => {
				started.push(name)
				if (name === "hold") {
					await blocker.promise
				}
			})
		priorities.hold = 0
		const runs = [run("hold"), run("a"), run("b")]
		await tick()
		priorities.a = 9
		blocker.resolve()
		await Promise.all(runs)
		expect(started).toEqual(["hold", "b", "a"])
	})

	test("an aborted task that is still waiting never starts", async () => {
		const scheduler = createScheduler(1)
		const blocker = deferred()
		const controller = new AbortController()
		let ran = false
		const first = scheduler.run({ priority: () => 0 }, () => blocker.promise)
		const waiting = scheduler.run(
			{ priority: () => 0, signal: controller.signal },
			async () => {
				ran = true
			}
		)
		await tick()
		controller.abort(new Error("cancelled"))
		await expect(waiting).rejects.toThrow("cancelled")
		blocker.resolve()
		await first
		expect(ran).toBe(false)
		expect(scheduler.queued()).toBe(0)
	})

	test("a failing task frees its slot", async () => {
		const scheduler = createScheduler(1)
		const failing = scheduler.run({ priority: () => 0 }, async () => {
			throw new Error("boom")
		})
		const next = scheduler.run({ priority: () => 0 }, async () => "done")
		await expect(failing).rejects.toThrow("boom")
		expect(await next).toBe("done")
	})
})

describe("panelPriority", () => {
	test("orders top to bottom, then left to right", () => {
		expect(panelPriority({ x: 12, y: 0 }, true)).toBeGreaterThan(
			panelPriority({ x: 0, y: 0 }, true)
		)
		expect(panelPriority({ x: 0, y: 1 }, true)).toBeGreaterThan(
			panelPriority({ x: 23, y: 0 }, true)
		)
	})

	test("puts known off-screen panels after every visible or unknown one", () => {
		expect(panelPriority({ x: 0, y: 500 }, undefined)).toBeLessThan(
			panelPriority({ x: 0, y: 0 }, false)
		)
		expect(panelPriority({ x: 0, y: 500 }, true)).toBeLessThan(
			panelPriority({ x: 0, y: 0 }, false)
		)
	})
})

describe("staggeredInterval", () => {
	test("is stable per panel and stays within the spread", () => {
		const first = staggeredInterval(10_000, "panel-a")
		expect(staggeredInterval(10_000, "panel-a")).toBe(first)
		for (const id of ["a", "b", "c", "panel-9", "01a2616c-9dd7"]) {
			const value = staggeredInterval(10_000, id)
			expect(value).toBeGreaterThanOrEqual(10_000)
			expect(value).toBeLessThan(11_000)
		}
	})

	test("spreads panels sharing an interval", () => {
		const values = new Set(
			Array.from({ length: 20 }, (_, index) =>
				staggeredInterval(30_000, `panel-${index}`)
			)
		)
		expect(values.size).toBeGreaterThan(10)
	})

	test("keeps short intervals close to what was asked", () => {
		expect(staggeredInterval(1000, "x")).toBeLessThan(1100)
	})
})
