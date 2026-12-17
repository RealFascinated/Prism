import { afterEach, describe, expect, test } from "bun:test"
import vectors from "../../test-vectors/actors.json"
import { Actor, lenientPoint, PrismClient, type PrismClientOptions, type PrismError } from "../src"

interface Received {
	headers: Headers
	body: any
	bytes: number
}

const UUID_V7_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const MAX_BODY_BYTES = 1_048_576

let server: ReturnType<typeof Bun.serve> | undefined
let received: Received[] = []
let respond: (attempt: number, body: any) => Response = () => Response.json({ accepted: 1, rejected: [] })

function start(): string {
	received = []
	server = Bun.serve({
		port: 0,
		async fetch(request) {
			const text = await request.text()
			const body = JSON.parse(text)
			received.push({ headers: request.headers, body, bytes: new TextEncoder().encode(text).length })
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
		client.queuePoint({ name: "page_view", value: 1.5, actor: new Actor("actor", "u1"), properties: { plan: "pro" } })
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
				actor: new Actor("actor", "a".repeat(1024)),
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

	test("lenient construction rejects an invalid actor instead of repairing it", () => {
		expect(() => lenientPoint({ name: "x", actor: { kind: "player", id: "a".repeat(1025) } as Actor })).toThrow(RangeError)
		expect(() => lenientPoint({ name: "x", actor: { kind: "player", id: "" } as Actor })).toThrow(RangeError)
		expect(() => lenientPoint({ name: "x", actor: { kind: "Player", id: "a" } as Actor })).toThrow(RangeError)
		expect(() => lenientPoint({ name: "x", actor: "p1" as unknown as Actor })).toThrow(TypeError)
		expect(lenientPoint({ name: "x", actor: new Actor("player", "a".repeat(1024)) }).actor?.id).toHaveLength(1024)
	})

	test("an actor is frozen and a queued point keeps the actor it had", async () => {
		const actor = new Actor("player", "p1")
		expect(Object.isFrozen(actor)).toBe(true)
		expect(() => {
			;(actor as { id: string }).id = "other"
		}).toThrow(TypeError)
		const { client } = newClient({ flushInterval: 60_000 })
		const plain = { kind: "player", id: "p2" } as Actor
		client.queuePoint({ name: "x", actor: plain })
		;(plain as { id: string }).id = "changed"
		await client.close()
		expect(received[0]!.body.events[0].actor_kind).toBe("player")
		expect(received[0]!.body.events[0].actor_id).toBe("p2")
	})

	test("rejects an invalid actor on a strict client", () => {
		const { client } = newClient({ flushInterval: 60_000 })
		expect(() => new Actor("Player", "p1")).toThrow(RangeError)
		expect(() => new Actor("player", "   ")).toThrow(RangeError)
		expect(() => new Actor("player", "a".repeat(1025))).toThrow(RangeError)
		expect(() => client.queuePoint({ name: "x", actor: { kind: "player", id: "a".repeat(1025) } as Actor })).toThrow(RangeError)
		expect(new Actor("player", "a".repeat(1024)).id).toHaveLength(1024)
	})

	test("traits send a full snapshot with one revision kept across retries", async () => {
		respond = (attempt) =>
			attempt === 1 ? Response.json({ code: "ingest_unavailable" }, { status: 503 }) : Response.json({ accepted: 1, rejected: [] })
		const { client, errors } = newClient({ flushInterval: 60_000, defaultProperties: { server: "eu1" } })
		expect(client.traits(new Actor("player", "p1"), { rank: "gold" })).toBe(true)
		await client.close()
		expect(errors).toHaveLength(0)
		expect(received).toHaveLength(2)
		expect(new Set(received.map((request) => request.body.batch_id)).size).toBe(1)
		const [first, second] = received.map((request) => request.body.events[0])
		expect(first.event_name).toBe("prism.actor_traits")
		expect(first.actor_kind).toBe("player")
		expect(first.actor_id).toBe("p1")
		expect(first.properties).toEqual({ server: "eu1", rank: "gold", trait_revision: expect.stringMatching(UUID_V7_PATTERN) })
		expect(second.properties.trait_revision).toBe(first.properties.trait_revision)
	})

	test("each traits call gets its own revision and an empty snapshot is allowed", async () => {
		const { client } = newClient({ flushInterval: 60_000 })
		client.traits(new Actor("player", "p1"), { rank: "gold" })
		client.traits(new Actor("player", "p1"), {})
		await client.close()
		const [first, second] = received[0]!.body.events
		expect(first.properties.trait_revision).not.toBe(second.properties.trait_revision)
		expect(second.properties).toEqual({ trait_revision: expect.stringMatching(UUID_V7_PATTERN) })
	})

	test("traits reject the reserved revision key and invalid values, even when lenient", () => {
		const { client } = newClient({ flushInterval: 60_000, lenient: true })
		const actor = new Actor("player", "p1")
		expect(() => client.traits(actor, { trait_revision: "mine" })).toThrow(RangeError)
		expect(() => client.traits(actor, { "1bad": "v" })).toThrow(RangeError)
		expect(() => client.traits(actor, { key: {} as never })).toThrow(TypeError)
		expect(() => client.traits({ kind: "player", id: "" } as Actor, { rank: "gold" })).toThrow(RangeError)
	})

	test("a request body stays within 1 MiB and large batches are split", async () => {
		const { client } = newClient({ flushInterval: 60_000 })
		const properties = Object.fromEntries(Array.from({ length: 20 }, (_, index) => [`k${index}`, "v".repeat(1024)]))
		for (let index = 0; index < 100; index++) {
			client.queuePoint({ name: "big", properties })
		}
		await client.close()
		expect(received.length).toBeGreaterThan(1)
		expect(received.every((request) => request.bytes <= MAX_BODY_BYTES)).toBe(true)
		expect(received.reduce((total, request) => total + request.body.events.length, 0)).toBe(100)
	})

	test("a mixed batch counts accepted points and reports each rejected one by name", async () => {
		const wireCase = vectors.wireRejections[0]!
		expect(() => new Actor(wireCase.kind, "")).toThrow(RangeError)
		const sendable = wireCase.events.filter((event) => event.actor !== "")
		const expectedRejections: { index: number; code: string }[] = []
		const { client, errors } = newClient({ flushInterval: 60_000 })
		sendable.forEach((event, index) => {
			client.queuePoint({ name: event.name, actor: new Actor(wireCase.kind, event.actor) })
			if (event.expected !== "accepted") {
				expectedRejections.push({ index, code: event.expected })
			}
		})
		respond = () =>
			Response.json({
				accepted: sendable.length - expectedRejections.length,
				rejected: expectedRejections.map(({ index, code }) => ({ index, code, message: "outside the window" })),
				accepted_metrics: 0,
				overflowed_metrics: 0,
				rejected_metrics: [],
			})
		await client.flush()
		expect(client.stats()).toMatchObject({ sent: wireCase.expected.accepted, failed: expectedRejections.length })
		expect(errors.map((error) => error.reason)).toEqual(["point_rejected", "point_rejected"])
		expect(errors.map((error) => error.pointName)).toEqual(["page_view", "page_view"])
		expect(errors.map((error) => error.message)).toEqual([
			"point 'page_view' rejected: timestamp_out_of_window: outside the window",
			"point 'page_view' rejected: timestamp_out_of_window: outside the window",
		])
		await client.close()
	})

	test("stats count the metric points the server accepted and overflowed", async () => {
		respond = () =>
			Response.json({ accepted: 0, rejected: [], accepted_metrics: 4, overflowed_metrics: 1, rejected_metrics: [] })
		const { client } = newClient({ flushInterval: 60_000, metricsFlushIntervalMs: 60_000 })
		for (const route of ["a", "b", "c", "d"]) {
			client.counter("hits", { route }).add()
		}
		await client.flush()
		expect(client.stats()).toMatchObject({ acceptedMetrics: 4, overflowedMetrics: 1 })
		await client.close()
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
