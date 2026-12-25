import { afterEach, describe, expect, test } from "bun:test"
import vectors from "../../test-vectors/actors.json"
import { Actor, PrismClient, type PrismClientOptions, type PrismError } from "../src"

interface Received {
	headers: Headers
	body: any
	bytes: number
}

const UUID_V7_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/
const MAX_BODY_BYTES = 1_048_576

let server: ReturnType<typeof Bun.serve> | undefined
let received: Received[] = []
let respond: (attempt: number, body: any) => Response = () => Response.json({ accepted: 1, rejected: [], accepted_metrics: 0, overflowed_metrics: 0, rejected_metrics: [] })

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
	respond = () => Response.json({ accepted: 1, rejected: [], accepted_metrics: 0, overflowed_metrics: 0, rejected_metrics: [] })
})

describe("PrismClient", () => {
	test("sends a Bearer header and a snake_case body", async () => {
		const { client } = newClient()
		client.queuePoint({ name: "page_view", value: 1.5, actor: new Actor("actor", "u1"), properties: { plan: "pro" } })
		await client.close()
		expect(received).toHaveLength(1)
		expect(received[0]!.headers.get("authorization")).toBe("Bearer secret-key")
		const { events } = received[0]!.body
		expect(events).toHaveLength(1)
		expect(events[0].event_name).toBe("page_view")
		expect(events[0].value).toBe(1.5)
		expect(events[0].actor_kind).toBe("actor")
		expect(events[0].actor_id).toBe("u1")
		expect(events[0].properties).toEqual({ plan: "pro" })
		expect(JSON.stringify(received[0]!.body)).not.toContain("secret-key")
	})

	test("sends a full batch immediately and the remainder on the flush interval", async () => {
		const { client } = newClient({ maxBatchSize: 3, flushInterval: 30 })
		for (let i = 0; i < 4; i++) {
			client.queuePoint({ name: `p${i}` })
		}
		await Bun.sleep(100)
		expect(received.map((request) => request.body.events.length)).toEqual([3, 1])
		await client.close()
	})

	test("retries 503 with the same batch id", async () => {
		respond = (attempt) =>
			attempt < 3
				? Response.json({ code: "ingest_unavailable" }, { status: 503 })
				: Response.json({ accepted: 1, rejected: [], accepted_metrics: 0, overflowed_metrics: 0, rejected_metrics: [] })
		const { client, errors } = newClient()
		client.queuePoint({ name: "retry_me" })
		await client.flush()
		expect(received).toHaveLength(3)
		expect(new Set(received.map((request) => request.body.batch_id)).size).toBe(1)
		expect(errors).toHaveLength(0)
		await client.close()
	})

	test("regression: maxRetries must be a whole number of 0 or more", async () => {
		for (const maxRetries of [Number.NaN, -1, 1.5, Number.POSITIVE_INFINITY]) {
			expect(() => newClient({ maxRetries })).toThrow(RangeError)
		}
		const { client } = newClient({ maxRetries: 0 })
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

	test.each([
		{
			label: "problem json",
			response: () =>
				Response.json({ code: "invalid_batch", detail: "events[0].event_name is blank" }, { status: 400 }),
			expected: ["400", "invalid_batch", "events[0].event_name is blank"],
			unexpected: ["endpoint URL"],
		},
		{
			label: "non-problem body",
			response: () =>
				new Response(`<html>Not Acceptable ${"x".repeat(400)}</html>`, {
					status: 406,
					headers: { "Content-Type": "text/html" },
				}),
			expected: ["406", "text/html", "<html>Not Acceptable", "check the configured endpoint URL"],
			unexpected: [],
		},
	])("describes a rejected batch ($label)", async ({ response, expected, unexpected }) => {
		respond = response
		const { client, errors } = newClient()
		client.queuePoint({ name: "bad" })
		await client.flush()
		expect(errors).toHaveLength(1)
		const message = errors[0]!.message
		for (const fragment of expected) {
			expect(message).toContain(fragment)
		}
		for (const fragment of unexpected) {
			expect(message).not.toContain(fragment)
		}
		expect(message).toContain("/v1/ingest")
		expect(message.length).toBeLessThan(550)
		await client.close()
	})

	test("reports a rejected metric by name", async () => {
		respond = () =>
			Response.json({
				accepted: 0,
				rejected: [],
				accepted_metrics: 0,
				overflowed_metrics: 0,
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
		const after = Date.now()
		await Bun.sleep(50)
		await client.close()
		const timestamp = Date.parse(received[0]!.body.events[0].timestamp)
		expect(timestamp).toBeGreaterThanOrEqual(before)
		expect(timestamp).toBeLessThanOrEqual(after)
	})

	test("rejects invalid points immediately", async () => {
		const { client } = newClient({ flushInterval: 60_000 })
		expect(() => client.queuePoint({ name: "" })).toThrow(TypeError)
		expect(() => client.queuePoint({ name: "x", properties: { "1bad": "v" } })).toThrow(RangeError)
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

	test("an invalid actor throws at the call site instead of being repaired", () => {
		const { client } = newClient({ flushInterval: 60_000 })
		expect(() => new Actor("Player", "p1")).toThrow(RangeError)
		expect(() => new Actor("player", "   ")).toThrow(RangeError)
		expect(() => new Actor("player", "a".repeat(1025))).toThrow(RangeError)
		expect(() => client.queuePoint({ name: "x", actor: { kind: "player", id: "a".repeat(1025) } as Actor })).toThrow(RangeError)
		expect(() => client.queuePoint({ name: "x", actor: { kind: "player", id: "" } as Actor })).toThrow(RangeError)
		expect(() => client.queuePoint({ name: "x", actor: { kind: "Player", id: "a" } as Actor })).toThrow(RangeError)
		expect(new Actor("player", "a".repeat(1024)).id).toHaveLength(1024)
	})

	test("a 2xx answer that is not an ingest response is a failure, not a sent batch", async () => {
		respond = () => new Response("<html>ok</html>", { status: 200, headers: { "Content-Type": "text/html" } })
		const { client, errors } = newClient({ flushInterval: 60_000 })
		client.queuePoint({ name: "page_view" })
		await client.flush()
		expect(received).toHaveLength(1)
		expect(errors.map((error) => error.reason)).toEqual(["batch_rejected"])
		expect(client.stats()).toMatchObject({ sent: 0, failed: 1 })
		await client.close()
	})

	test("an actor is copied when a point is queued, so later edits do not change the sent event", async () => {
		const { client } = newClient({ flushInterval: 60_000 })
		const plain = { kind: "player", id: "p2" } as Actor
		client.queuePoint({ name: "x", actor: plain })
		;(plain as { id: string }).id = "changed"
		await client.close()
		expect(received[0]!.body.events[0].actor_kind).toBe("player")
		expect(received[0]!.body.events[0].actor_id).toBe("p2")
	})

	test("traits send a full snapshot with one revision kept across retries, and each call gets its own revision", async () => {
		respond = (attempt) =>
			attempt === 1 ? Response.json({ code: "ingest_unavailable" }, { status: 503 }) : Response.json({ accepted: 1, rejected: [], accepted_metrics: 0, overflowed_metrics: 0, rejected_metrics: [] })
		const { client, errors } = newClient({ flushInterval: 60_000, defaultProperties: { server: "eu1" } })
		expect(client.traits(new Actor("player", "p1"), { rank: "gold" })).toBe(true)
		expect(client.traits(new Actor("player", "p1"), {})).toBe(true)
		await client.close()
		expect(errors).toHaveLength(0)
		expect(received).toHaveLength(2)
		expect(new Set(received.map((request) => request.body.batch_id)).size).toBe(1)
		const [gold, empty] = received[1]!.body.events
		expect(gold.event_name).toBe("prism.actor_traits")
		expect(gold.actor_kind).toBe("player")
		expect(gold.actor_id).toBe("p1")
		expect(gold.properties).toEqual({ server: "eu1", rank: "gold", trait_revision: expect.stringMatching(UUID_V7_PATTERN) })
		expect(empty.properties).toEqual({ server: "eu1", trait_revision: expect.stringMatching(UUID_V7_PATTERN) })
		expect(empty.properties.trait_revision).not.toBe(gold.properties.trait_revision)
		const [firstAttemptGold, firstAttemptEmpty] = received[0]!.body.events
		expect(firstAttemptGold.properties.trait_revision).toBe(gold.properties.trait_revision)
		expect(firstAttemptEmpty.properties.trait_revision).toBe(empty.properties.trait_revision)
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
		await client.close()
	})

	test("stats returns an immutable snapshot", async () => {
		respond = (attempt) =>
			attempt === 1
				? Response.json({ code: "ingest_unavailable" }, { status: 503 })
				: Response.json({
						accepted: 1,
						rejected: [{ index: 1, code: "timestamp_out_of_window", message: "old" }],
						accepted_metrics: 0,
						overflowed_metrics: 0,
						rejected_metrics: [],
					})
		const { client } = newClient({ flushInterval: 60_000, maxQueueSize: 3 })
		client.queuePoint({ name: "a" })
		client.queuePoint({ name: "b" })
		client.queuePoint({ name: "c" })
		client.queuePoint({ name: "d" })
		const before = client.stats()
		expect(before).toMatchObject({ queued: 3, sent: 0, dropped: 1, failed: 0 })
		await client.flush()
		expect(Object.isFrozen(before)).toBe(true)
		expect(before).toMatchObject({ queued: 3, sent: 0, dropped: 1, failed: 0 })
		const after = client.stats()
		expect(after).toMatchObject({ queued: 0, sent: 2, dropped: 1, failed: 1, retriedBatches: 1 })
		expect(typeof after.lastErrorAt).toBe("number")
		await client.close()
	})
})
