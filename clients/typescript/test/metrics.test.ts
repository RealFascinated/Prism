import { afterEach, describe, expect, test } from "bun:test"
import vectors from "../../test-vectors/histogram-v1.json"
import { PrismClient, type PrismClientOptions, type PrismError } from "../src"
import { bucketIndex, collapseBuckets, representativeValue } from "../src/histogram.ts"
import { MetricRegistry } from "../src/metrics.ts"

function toMap(record: Record<string, number>): Map<number, number> {
	return new Map(Object.entries(record).map(([index, count]) => [Number(index), count]))
}

function toRecord(map: Map<number, number>): Record<string, number> {
	return Object.fromEntries([...map].map(([index, count]) => [String(index), count]))
}

function newRegistry(maxSeriesPerMetric = 1000) {
	const warnings: { reason: string; message: string }[] = []
	const registry = new MetricRegistry(maxSeriesPerMetric, (reason, message) => warnings.push({ reason, message }), 1_000)
	return { registry, warnings }
}

describe("histogram vectors", () => {
	test("bucket index", () => {
		for (const testCase of vectors.index.cases as { value: number; index?: number; zero?: boolean }[]) {
			const { registry } = newRegistry()
			registry.histogram("v").record(testCase.value)
			const [point] = registry.collect(2_000)
			if (testCase.zero) {
				expect(point!.histogram!.zero).toBe(1)
				expect(point!.histogram!.buckets).toEqual({})
			} else {
				expect(bucketIndex(testCase.value)).toBe(testCase.index!)
				expect(point!.histogram!.buckets).toEqual({ [String(testCase.index)]: 1 })
				expect(point!.histogram!.zero).toBe(0)
			}
		}
	})

	test("representative value", () => {
		for (const testCase of vectors.representative.cases) {
			const actual = representativeValue(testCase.index)
			expect(Math.abs(actual - testCase.value) / testCase.value).toBeLessThan(vectors.representative.relativeTolerance)
		}
	})

	test("collapse", () => {
		for (const testCase of vectors.collapse as unknown as { maxBuckets: number; input: Record<string, number>; expected: Record<string, number> }[]) {
			expect(toRecord(collapseBuckets(toMap(testCase.input), testCase.maxBuckets))).toEqual(testCase.expected)
		}
	})

	test("flush payloads", () => {
		for (const testCase of vectors.flush) {
			const { registry } = newRegistry()
			for (const operation of testCase.operations as { op: string; name: string; labels: Record<string, string>; value?: number }[]) {
				if (operation.op === "counter.add") {
					registry.counter(operation.name, operation.labels).add(operation.value)
				} else if (operation.op === "gauge.set") {
					registry.gauge(operation.name, operation.labels).set(operation.value!)
				} else if (operation.op === "gauge.get") {
					registry.gauge(operation.name, operation.labels)
				} else {
					registry.histogram(operation.name, operation.labels).record(operation.value!)
				}
			}
			const points = registry.collect(2_000).map(({ start, end, ...rest }) => rest)
			expect(points).toEqual(testCase.expected as any)
		}
	})
})

describe("MetricRegistry", () => {
	test("windows follow the previous collection and empty windows send nothing", () => {
		const { registry } = newRegistry()
		registry.counter("hits").add()
		expect(registry.collect(2_000).map(({ start, end, value }) => ({ start, end, value }))).toEqual([
			{ start: 1_000, end: 2_000, value: 1 },
		])
		expect(registry.collect(3_000)).toEqual([])
		registry.counter("hits").add(4)
		expect(registry.collect(4_000)[0]).toMatchObject({ start: 3_000, end: 4_000, value: 4 })
	})

	test("a gauge is sent every window once set", () => {
		const { registry } = newRegistry()
		registry.gauge("temp").set(3)
		expect(registry.collect(2_000)).toHaveLength(1)
		expect(registry.collect(3_000)[0]!.value).toBe(3)
	})

	test("the window never exceeds one hour", () => {
		const { registry } = newRegistry()
		registry.counter("hits").add()
		const [point] = registry.collect(1_000 + 5 * 3_600_000)
		expect(point!.end - point!.start).toBe(3_600_000)
	})

	test("same name and labels share state", () => {
		const { registry } = newRegistry()
		registry.counter("hits", { a: "1", b: "2" }).add(2)
		registry.counter("hits", { b: "2", a: "1" }).add(3)
		const points = registry.collect(2_000)
		expect(points).toHaveLength(1)
		expect(points[0]!.value).toBe(5)
	})

	test("label sets beyond the cap are dropped locally with one warning and no overflow series", () => {
		const { registry, warnings } = newRegistry(2)
		for (const user of ["a", "b", "c", "d"]) {
			registry.counter("hits", { user }).add()
		}
		const points = registry.collect(2_000)
		expect(points.map((point) => point.labels)).toEqual([{ user: "a" }, { user: "b" }])
		expect(warnings.filter((warning) => warning.reason === "metric_series_overflow")).toHaveLength(1)
	})

	test("the reserved overflow label is refused with a warning and never sent", () => {
		const { registry, warnings } = newRegistry()
		registry.counter("hits", { __overflow__: "true" }).add()
		registry.counter("hits", { route: "/a" }).add()
		expect(registry.collect(2_000).map((point) => point.labels)).toEqual([{ route: "/a" }])
		expect(warnings).toEqual([
			{
				reason: "invalid_metric",
				message: "label '__overflow__' of metric 'hits' is reserved for the server, the series is not recorded",
			},
		])
	})

	test("invalid names and labels are dropped with a warning instead of throwing", () => {
		const { registry, warnings } = newRegistry()
		registry.counter("1bad name").add()
		registry.counter("ok", { "": "x", long: "v".repeat(257), good: "yes" }).add()
		const tooMany: Record<string, string> = {}
		for (let i = 0; i < 20; i++) {
			tooMany[`k${i}`] = "v"
		}
		registry.gauge("many", tooMany).set(1)
		const points = registry.collect(2_000)
		expect(points.map((point) => point.name).sort()).toEqual(["many", "ok"])
		expect(points.find((point) => point.name === "ok")!.labels).toEqual({ good: "yes" })
		expect(Object.keys(points.find((point) => point.name === "many")!.labels)).toHaveLength(16)
		expect(warnings.length).toBeGreaterThanOrEqual(3)
	})

	test("a name cannot change kind", () => {
		const { registry, warnings } = newRegistry()
		registry.counter("x").add()
		registry.gauge("x").set(1)
		expect(registry.collect(2_000)).toHaveLength(1)
		expect(warnings).toHaveLength(1)
	})

	test("negative and non-finite values are ignored with a warning", () => {
		const { registry, warnings } = newRegistry()
		registry.counter("c").add(-1)
		registry.gauge("g").set(Number.NaN)
		registry.histogram("h").record(Number.POSITIVE_INFINITY)
		expect(registry.collect(2_000)).toEqual([])
		expect(warnings).toHaveLength(3)
	})

	test("histogram timers record milliseconds", async () => {
		const { registry } = newRegistry()
		const histogram = registry.histogram("t")
		const stop = histogram.startTimer()
		await Bun.sleep(5)
		stop()
		await histogram.time(() => Bun.sleep(5))
		expect(() =>
			histogram.time(() => {
				throw new Error("boom")
			}),
		).toThrow("boom")
		const [point] = registry.collect(2_000)
		expect(point!.histogram!.count).toBe(3)
		expect(point!.histogram!.min).toBeGreaterThan(0)
	})

	test("more buckets than the limit are collapsed", () => {
		const { registry } = newRegistry()
		const histogram = registry.histogram("wide")
		for (let i = 0; i < 600; i++) {
			histogram.record(1.02 ** (i - 100) * 0.999)
		}
		const [point] = registry.collect(2_000)
		expect(Object.keys(point!.histogram!.buckets)).toHaveLength(512)
		const total = Object.values(point!.histogram!.buckets).reduce((sum, count) => sum + count, 0)
		expect(total).toBe(600)
	})
})

describe("PrismClient metrics", () => {
	let server: ReturnType<typeof Bun.serve> | undefined
	let received: any[] = []

	function newClient(options: PrismClientOptions = {}) {
		received = []
		server = Bun.serve({
			port: 0,
			async fetch(request) {
				received.push(await request.json())
				return Response.json({ accepted: 1, rejected: [] })
			},
		})
		const errors: PrismError[] = []
		const client = new PrismClient(`http://localhost:${server.port}`, "key", {
			onError: (error) => errors.push(error),
			...options,
		})
		return { client, errors }
	}

	afterEach(async () => {
		await server?.stop(true)
		server = undefined
	})

	test("flush sends one point per series next to the events", async () => {
		const { client } = newClient({ metricsFlushIntervalMs: 60_000 })
		client.counter("hits", { route: "/" }).add(2)
		client.gauge("depth").set(5)
		client.histogram("latency").record(12)
		client.queuePoint({ name: "page_view" })
		await client.flush()
		expect(received).toHaveLength(1)
		expect(received[0].events).toHaveLength(1)
		expect(received[0].metrics.map((metric: any) => metric.kind).sort()).toEqual(["counter", "gauge", "histogram"])
		expect(received[0].metrics[0].end).toBeGreaterThan(received[0].metrics[0].start)
		await client.close()
	})

	test("the interval turns metrics into points on its own", async () => {
		const { client } = newClient({ metricsFlushIntervalMs: 30 })
		client.counter("ticks").add()
		await Bun.sleep(300)
		expect(received.flatMap((request) => request.metrics ?? [])).toHaveLength(1)
		await client.close()
	})

	test("close sends the pending metrics and empty windows send nothing", async () => {
		const { client } = newClient({ metricsFlushIntervalMs: 60_000 })
		client.counter("last").add(7)
		await client.close()
		expect(received).toHaveLength(1)
		expect(received[0].metrics[0]).toMatchObject({ name: "last", kind: "counter", value: 7, labels: {} })
		const second = newClient({ metricsFlushIntervalMs: 60_000 })
		await second.client.close()
		expect(received).toHaveLength(0)
	})

	test("metric points count towards the batch size", async () => {
		const { client } = newClient({ metricsFlushIntervalMs: 60_000, maxBatchSize: 2 })
		for (const route of ["a", "b", "c"]) {
			client.counter("hits", { route }).add()
		}
		await client.close()
		expect(received.map((request) => request.metrics.length)).toEqual([2, 1])
	})

	test("warnings reach onError without counting as lost points", async () => {
		const { client, errors } = newClient({ maxSeriesPerMetric: 1, metricsFlushIntervalMs: 60_000 })
		client.counter("bad name")
		client.counter("hits", { a: "1" })
		client.counter("hits", { a: "2" })
		expect(errors.map((error) => error.reason)).toEqual(["invalid_metric", "metric_series_overflow"])
		expect(client.stats().failed + client.stats().dropped).toBe(0)
		await client.close()
	})
})
