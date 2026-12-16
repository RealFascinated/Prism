import { afterEach, describe, expect, test } from "bun:test"
import { lenientPoint, PrismClient, type PrismClientOptions, type PrismError } from "../src"

interface Received {
	headers: Headers
	body: any
}

let server: ReturnType<typeof Bun.serve> | undefined
let received: Received[] = []
let respond: (attempt: number, body: any) => Response = () => Response.json({ accepted: 1, rejected: [] })

function start(): string {
	received = []
	server = Bun.serve({
		port: 0,
		async fetch(request) {
			const body = await request.json()
			received.push({ headers: request.headers, body })
			return respond(received.length, body)
		},
	})
	return `http://localhost:${server.port}`
}

function newClient(options: PrismClientOptions = {}) {
	const errors: PrismError[] = []
	const client = new PrismClient(start(), "secret-key", {
		onError: (error) => errors.push(error),
		initialBackoff: 5,
		maxBackoff: 20,
		...options,
	})
	return { client, errors }
}

afterEach(async () => {
	await server?.stop(true)
	server = undefined
	respond = () => Response.json({ accepted: 1, rejected: [] })
})

describe("PrismClient", () => {
	test("sends a Bearer header and a snake_case body", async () => {
		const { client } = newClient()
		client.queuePoint({ name: "page_view", value: 1.5, actorId: "u1", properties: { plan: "pro" } })
		await client.close()
		expect(received).toHaveLength(1)
		expect(received[0]!.headers.get("authorization")).toBe("Bearer secret-key")
		const { batch_id, sent_at, events } = received[0]!.body
		expect(batch_id).toMatch(/^[0-9a-f-]{36}$/)
		expect(Number.isNaN(Date.parse(sent_at))).toBe(false)
		expect(events).toHaveLength(1)
		expect(events[0].event_name).toBe("page_view")
		expect(events[0].value).toBe(1.5)
		expect(events[0].actor_kind).toBe("actor")
		expect(events[0].actor_id).toBe("u1")
		expect(events[0].properties).toEqual({ plan: "pro" })
		expect(Number.isNaN(Date.parse(events[0].timestamp))).toBe(false)
		expect(JSON.stringify(received[0]!.body)).not.toContain("secret-key")
	})

	test("sends a full batch immediately", async () => {
		const { client } = newClient({ maxBatchSize: 3, flushInterval: 60_000 })
		for (let i = 0; i < 3; i++) {
			client.queuePoint({ name: `p${i}` })
		}
		await Bun.sleep(100)
		expect(received).toHaveLength(1)
		expect(received[0]!.body.events).toHaveLength(3)
		await client.close()
	})

	test("sends on the flush interval", async () => {
		const { client } = newClient({ flushInterval: 30 })
		client.queuePoint({ name: "tick" })
		await Bun.sleep(200)
		expect(received).toHaveLength(1)
		await client.close()
	})

	test("splits a flush into batches of the batch size", async () => {
		const { client } = newClient({ maxBatchSize: 2, flushInterval: 60_000 })
		for (let i = 0; i < 5; i++) {
			client.queuePoint({ name: `p${i}` })
		}
		await client.flush()
		expect(received.map((request) => request.body.events.length)).toEqual([2, 2, 1])
		await client.close()
	})

	test("retries 503 with the same batch id", async () => {
		respond = (attempt) =>
			attempt < 3
				? Response.json({ code: "ingest_unavailable" }, { status: 503 })
				: Response.json({ accepted: 1, rejected: [] })
		const { client, errors } = newClient()
		client.queuePoint({ name: "retry_me" })
		await client.flush()
		expect(received).toHaveLength(3)
		expect(new Set(received.map((request) => request.body.batch_id)).size).toBe(1)
		expect(errors).toHaveLength(0)
		await client.close()
	})

	test("reports retries exhausted", async () => {
		respond = () => new Response("", { status: 503 })
		const { client, errors } = newClient({ maxRetries: 2 })
		client.queuePoint({ name: "lost" })
		await client.flush()
		expect(received).toHaveLength(3)
		expect(errors).toHaveLength(1)
		expect(errors[0]!.reason).toBe("retries_exhausted")
		expect(errors[0]!.pointCount).toBe(1)
		await client.close()
	})

	test("does not retry 401 and reports it", async () => {
		respond = () => Response.json({ code: "invalid_key" }, { status: 401 })
		const { client, errors } = newClient()
		client.queuePoint({ name: "denied" })
		await client.flush()
		expect(received).toHaveLength(1)
		expect(errors).toHaveLength(1)
		expect(errors[0]!.reason).toBe("batch_rejected")
		expect(errors[0]!.statusCode).toBe(401)
		expect(errors[0]!.message).toContain("invalid_key")
		await client.close()
	})

	test("includes the problem code and detail when the batch is rejected", async () => {
		respond = () =>
			Response.json(
				{ code: "invalid_batch", detail: "events[0].event_name is blank" },
				{ status: 400 },
			)
		const { client, errors } = newClient()
		client.queuePoint({ name: "bad" })
		await client.flush()
		expect(errors).toHaveLength(1)
		expect(errors[0]!.message).toContain("400")
		expect(errors[0]!.message).toContain("invalid_batch")
		expect(errors[0]!.message).toContain("/v1/ingest")
		expect(errors[0]!.message).not.toContain("endpoint URL")
		expect(errors[0]!.message).toContain("events[0].event_name is blank")
		await client.close()
	})

	test("describes a non-problem rejection with content type and body excerpt", async () => {
		respond = () =>
			new Response(`<html>Not Acceptable ${"x".repeat(400)}</html>`, {
				status: 406,
				headers: { "Content-Type": "text/html" },
			})
		const { client, errors } = newClient()
		client.queuePoint({ name: "bad" })
		await client.flush()
		expect(errors).toHaveLength(1)
		const message = errors[0]!.message
		expect(message).toContain("406")
		expect(message).toContain("text/html")
		expect(message).toContain("<html>Not Acceptable")
		expect(message).toContain("/v1/ingest")
		expect(message).toContain("check the configured endpoint URL")
		expect(message.length).toBeLessThan(550)
		await client.close()
	})

	test("describes an empty rejection body", async () => {
		respond = () => new Response(null, { status: 406 })
		const { client, errors } = newClient()
		client.queuePoint({ name: "bad" })
		await client.flush()
		expect(errors[0]!.message).toContain("406")
		expect(errors[0]!.message).toContain("empty body")
		await client.close()
	})

	test("reports a rejected metric by name", async () => {
		respond = () =>
			Response.json({
				accepted: 0,
				rejected: [],
				rejected_metrics: [{ index: 0, code: "invalid_metric", message: "bad name" }],
			})
		const { client, errors } = newClient()
		client.counter("requests").add(1)
		await client.flush()
		expect(errors).toHaveLength(1)
		expect(errors[0]!.reason).toBe("point_rejected")
		expect(errors[0]!.pointName).toBe("requests")
		expect(errors[0]!.message).toContain("invalid_metric: bad name")
		await client.close()
	})

	test("reports a rejected point by name", async () => {
		respond = () =>
			Response.json({
				accepted: 1,
				rejected: [{ index: 1, code: "timestamp_out_of_window", message: "too old" }],
			})
		const { client, errors } = newClient()
		client.queuePoint({ name: "good" })
		client.queuePoint({ name: "stale" })
		await client.flush()
		expect(errors).toHaveLength(1)
		expect(errors[0]!.reason).toBe("point_rejected")
		expect(errors[0]!.pointName).toBe("stale")
		expect(errors[0]!.message).toContain("timestamp_out_of_window")
		await client.close()
	})

	test("drops the new point and reports when the queue is full", async () => {
		const { client, errors } = newClient({ maxQueueSize: 2, flushInterval: 60_000 })
		expect(client.queuePoint({ name: "a" })).toBe(true)
		expect(client.queuePoint({ name: "b" })).toBe(true)
		expect(client.queuePoint({ name: "c" })).toBe(false)
		expect(errors).toHaveLength(1)
		expect(errors[0]!.reason).toBe("queue_full")
		expect(errors[0]!.pointName).toBe("c")
		await client.close()
		expect(received[0]!.body.events.map((event: any) => event.event_name)).toEqual(["a", "b"])
	})

	test("flush drains and does nothing when empty", async () => {
		const { client } = newClient({ flushInterval: 60_000 })
		await client.flush()
		expect(received).toHaveLength(0)
		client.queuePoint({ name: "x" })
		await client.flush()
		expect(received).toHaveLength(1)
		await client.close()
	})

	test("close drains, is idempotent and refuses new points without throwing", async () => {
		const { client, errors } = newClient({ flushInterval: 60_000 })
		client.queuePoint({ name: "last" })
		await client.close()
		await client.close()
		expect(received).toHaveLength(1)
		expect(client.queuePoint({ name: "late" })).toBe(false)
		expect(client.queuePoint({ name: "" })).toBe(false)
		expect(errors.map((error) => error.reason)).toEqual(["queued_after_close", "queued_after_close"])
		expect(errors[0]!.pointName).toBe("late")
	})

	test("close reports points it could not send in time", async () => {
		respond = () => new Response("", { status: 503 })
		const { client, errors } = newClient({ closeTimeout: 50, initialBackoff: 1000, maxBackoff: 1000 })
		client.queuePoint({ name: "stuck" })
		await client.close()
		expect(errors.map((error) => error.reason)).toEqual(["closed"])
	})

	test("takes the timestamp when the point is queued", async () => {
		const { client } = newClient({ flushInterval: 60_000 })
		const before = Date.now()
		client.queuePoint({ name: "early" })
		await Bun.sleep(50)
		await client.close()
		const timestamp = Date.parse(received[0]!.body.events[0].timestamp)
		expect(timestamp).toBeGreaterThanOrEqual(before)
		expect(timestamp).toBeLessThan(before + 40)
	})

	test("rejects invalid points immediately", async () => {
		const { client } = newClient({ flushInterval: 60_000 })
		expect(() => client.queuePoint({ name: "" })).toThrow(TypeError)
		expect(() => client.queuePoint({ name: "x".repeat(129) })).toThrow(RangeError)
		expect(() => client.queuePoint({ name: "x", value: Number.NaN })).toThrow(TypeError)
		expect(() => client.queuePoint({ name: "x", properties: { "1bad": "v" } })).toThrow(RangeError)
		expect(() => client.queuePoint({ name: "x", properties: { key: "v".repeat(1025) } })).toThrow(RangeError)
		expect(() =>
			client.queuePoint({ name: "x", properties: { key: { nested: 1 } as never } }),
		).toThrow(TypeError)
		const tooMany = Object.fromEntries(Array.from({ length: 65 }, (_, i) => [`k${i}`, i]))
		expect(() => client.queuePoint({ name: "x", properties: tooMany })).toThrow(RangeError)
		await client.close()
		expect(received).toHaveLength(0)
	})

	test("merges default properties and lets the point win", async () => {
		const { client } = newClient({
			flushInterval: 60_000,
			defaultProperties: { server: "eu1", plan: "free" },
		})
		client.queuePoint({ name: "a", properties: { plan: "pro" } })
		client.queuePoint({ name: "b" })
		await client.close()
		const [first, second] = received[0]!.body.events
		expect(first.properties).toEqual({ server: "eu1", plan: "pro" })
		expect(second.properties).toEqual({ server: "eu1", plan: "free" })
	})

	test("validates default properties at construction", () => {
		expect(() => new PrismClient("http://x", "k", { defaultProperties: { "1bad": "v" } })).toThrow(RangeError)
		expect(() => new PrismClient("http://x", "k", { defaultProperties: { a: {} as never } })).toThrow(TypeError)
	})

	test("does not queue a point whose merged properties exceed the limit", async () => {
		const defaults = Object.fromEntries(Array.from({ length: 40 }, (_, i) => [`d${i}`, i]))
		const own = Object.fromEntries(Array.from({ length: 30 }, (_, i) => [`k${i}`, i]))
		const { client, errors } = newClient({ flushInterval: 60_000, defaultProperties: defaults })
		expect(client.queuePoint({ name: "big", properties: own })).toBe(false)
		expect(errors.map((error) => error.reason)).toEqual(["too_many_properties"])
		expect(client.stats().dropped).toBe(1)
		await client.close()
		expect(received).toHaveLength(0)
	})

	test("lenient mode repairs content but still rejects a bad name", async () => {
		const defaults = Object.fromEntries(Array.from({ length: 40 }, (_, i) => [`d${i}`, i]))
		const { client } = newClient({ flushInterval: 60_000, lenient: true, defaultProperties: defaults })
		const own = Object.fromEntries(Array.from({ length: 30 }, (_, i) => [`k${i}`, i]))
		expect(
			client.queuePoint({
				name: "x",
				value: Number.NaN,
				actorId: "a".repeat(2000),
				properties: { ...own, "1bad": "v", long: "v".repeat(2000), nested: {} as never },
			}),
		).toBe(true)
		expect(() => client.queuePoint({ name: " " })).toThrow(TypeError)
		await client.close()
		const event = received[0]!.body.events[0]
		expect(event.value).toBeUndefined()
		expect(event.actor_id).toHaveLength(1024)
		expect(Object.keys(event.properties)).toHaveLength(64)
		expect(event.properties["1bad"]).toBeUndefined()
		expect(event.properties.long).toHaveLength(1024)
		expect(event.properties.k29).toBe(29)
	})

	test("lenientPoint drops what it documents", () => {
		const point = lenientPoint({
			name: "x",
			properties: { ok: 1, bad: Number.POSITIVE_INFINITY, "a-b": "v", flag: true },
		})
		expect(point.properties).toEqual({ ok: 1, flag: true })
		expect(() => lenientPoint({ name: "x".repeat(129) })).toThrow(RangeError)
	})

	test("stats returns an immutable snapshot", async () => {
		respond = (attempt) =>
			attempt === 1
				? Response.json({ code: "ingest_unavailable" }, { status: 503 })
				: Response.json({
						accepted: 1,
						rejected: [{ index: 1, code: "timestamp_out_of_window", message: "old" }],
					})
		const { client } = newClient({ flushInterval: 60_000, maxQueueSize: 3 })
		client.queuePoint({ name: "a" })
		client.queuePoint({ name: "b" })
		client.queuePoint({ name: "c" })
		client.queuePoint({ name: "d" })
		const before = client.stats()
		expect(before).toMatchObject({ queued: 3, sent: 0, dropped: 1, failed: 0 })
		await client.flush()
		const after = client.stats()
		expect(after).toMatchObject({ queued: 0, sent: 2, dropped: 1, failed: 1, retriedBatches: 1 })
		expect(typeof after.lastErrorAt).toBe("number")
		expect(before.queued).toBe(3)
		expect(Object.isFrozen(after)).toBe(true)
		await client.close()
	})
})
