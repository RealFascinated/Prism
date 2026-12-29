import { describe, expect, test } from "bun:test"
import { type BatchOutcome, createBatcher } from "@/lib/http/query-batcher"

function setup(maxSize = 50, maxBytes = Infinity) {
	const sent: number[][] = []
	const signals: AbortSignal[] = []
	const batcher = createBatcher<number, number>({
		windowMs: 0,
		maxSize,
		maxBytes,
		bytesOf: (input) => Math.abs(input),
		run: async (inputs, signal) => {
			sent.push(inputs)
			signals.push(signal)
			return inputs.map((input): BatchOutcome<number> =>
				input < 0
					? { ok: false, error: new Error(`bad ${input}`) }
					: { ok: true, value: input * 2 }
			)
		},
	})
	return { batcher, sent, signals }
}

describe("createBatcher", () => {
	test("sends calls made together as one request and answers each its own value, failures included", async () => {
		const { batcher, sent } = setup()
		const results = await Promise.allSettled([
			batcher.load(1),
			batcher.load(-2),
			batcher.load(3),
		])
		expect(sent).toEqual([[1, -2, 3]])
		expect(results.map((result) => result.status)).toEqual([
			"fulfilled",
			"rejected",
			"fulfilled",
		])
		expect(results[2]).toEqual({ status: "fulfilled", value: 6 })
	})

	test("splits a batch at the maximum size", async () => {
		const { batcher, sent } = setup(2)
		await Promise.all([1, 2, 3, 4, 5].map((input) => batcher.load(input)))
		expect(sent).toEqual([[1, 2], [3, 4], [5]])
	})

	test("regression: splits a batch before it outgrows what the server accepts in one body", async () => {
		const { batcher, sent } = setup(50, 10)
		await Promise.all([4, 6, 1, 30, 9].map((input) => batcher.load(input)))
		expect(sent).toEqual([[4, 6], [1], [30], [9]])
	})

	test("leaves out a call aborted before the batch is sent", async () => {
		const { batcher, sent } = setup()
		const controller = new AbortController()
		const aborted = batcher.load(1, controller.signal)
		const kept = batcher.load(2)
		controller.abort(new Error("gone"))
		await expect(aborted).rejects.toThrow("gone")
		expect(await kept).toBe(4)
		expect(sent).toEqual([[2]])
	})

	test("aborts the request only when every call in it was aborted", async () => {
		let release: () => void = () => {}
		const signals: AbortSignal[] = []
		let markStarted: () => void = () => {}
		const started = new Promise<void>((resolve) => {
			markStarted = resolve
		})
		const batcher = createBatcher<number, number>({
			windowMs: 0,
			maxSize: 50,
			maxBytes: Infinity,
			bytesOf: () => 1,
			run: async (inputs, signal) => {
				signals.push(signal)
				markStarted()
				await new Promise<void>((resolve) => {
					release = resolve
				})
				return inputs.map((input) => ({ ok: true, value: input }))
			},
		})
		const first = new AbortController()
		const second = new AbortController()
		const calls = [
			batcher.load(1, first.signal),
			batcher.load(2, second.signal),
		].map((call) => call.catch(() => "aborted"))
		await started
		first.abort()
		expect(signals[0].aborted).toBe(false)
		second.abort()
		expect(signals[0].aborted).toBe(true)
		release()
		expect(await Promise.all(calls)).toEqual(["aborted", "aborted"])
	})
})
