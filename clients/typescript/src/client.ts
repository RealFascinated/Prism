import { Actor } from "./actor.ts"
import type { PrismError, PrismErrorReason } from "./error.ts"
import {
	MAX_BATCH_BYTES,
	MAX_EVENTS_PER_BATCH,
	MAX_PROPERTIES_PER_EVENT,
	TRAIT_REVISION_KEY,
	TRAITS_EVENT_NAME,
} from "./limits.ts"
import { type Counter, type Gauge, type Histogram, MetricRegistry } from "./metrics.ts"
import {
	copyActor,
	mergeProperties,
	type Point,
	type PropertyValue,
	validatePoint,
	validateProperties,
} from "./point.ts"
import { uuidv7 } from "./uuid.ts"
import type { IngestEvent, IngestMetric, IngestRequest, IngestResponse } from "./wire.ts"

export interface PrismClientOptions {
	/** How long points wait before they are sent, in milliseconds. Default 5000. */
	flushInterval?: number
	/** Points per request, at most 500. Default 500. */
	maxBatchSize?: number
	/** Points held in memory; further points are dropped. Default 10000. */
	maxQueueSize?: number
	/** Time limit for one request, in milliseconds. Default 10000. */
	requestTimeout?: number
	/** Retries after the first attempt. Default 5. */
	maxRetries?: number
	/** Delay before the first retry in milliseconds, doubled each retry. Default 500. */
	initialBackoff?: number
	/** Upper limit of the retry delay in milliseconds. Default 30000. */
	maxBackoff?: number
	/** How long `close()` waits for points to be sent, in milliseconds. Default 10000. */
	closeTimeout?: number
	/** How often aggregated metrics are turned into points, in milliseconds. Default 10000. */
	metricsFlushIntervalMs?: number
	/** Label sets kept per metric; further ones are dropped and reported to `onError`. Default 1000. */
	maxSeriesPerMetric?: number
	/** Properties added to every point. A property of the point itself wins. Checked once here. */
	defaultProperties?: Record<string, PropertyValue>
	/** Called for every problem that loses points. Default logs a warning. */
	onError?: (error: PrismError) => void
}

/** A snapshot of the counters of one client; all counts are points, not requests. */
export interface PrismStats {
	/** Points waiting to be sent right now. */
	readonly queued: number
	/** Points the server accepted. */
	readonly sent: number
	/** Points that were never queued: queue full, client closed or too many properties. */
	readonly dropped: number
	/** Points that were queued but lost: rejected, retries exhausted or abandoned at close. */
	readonly failed: number
	/** Batches that needed at least one retry. */
	readonly retriedBatches: number
	/** Metric points the server accepted. */
	readonly acceptedMetrics: number
	/** Accepted metric points the server merged into the overflow series of their metric. */
	readonly overflowedMetrics: number
	/** Time of the last reported error as milliseconds since the epoch, if there was one. */
	readonly lastErrorAt?: number
}

type QueuedPoint =
	| { kind: "event"; point: Point; timestamp: string }
	| { kind: "metric"; metric: IngestMetric }

const NOT_QUEUED_REASONS = new Set<PrismErrorReason>([
	"queue_full",
	"queued_after_close",
	"too_many_properties",
])

const KEEPALIVE_BODY_LIMIT = 60_000

/** Room kept for the batch id, send time and keys of a request; the rest of the body holds the items. */
const REQUEST_ENVELOPE_BYTES = 1024

const ITEM_BYTES_BUDGET = MAX_BATCH_BYTES - REQUEST_ENVELOPE_BYTES

const textEncoder = new TextEncoder()

/**
 * Records points to a Prism server in the background.
 *
 * `queuePoint` returns immediately and never throws because of the client state or the network:
 * it returns false and tells `onError` when the point was not queued. Queued points are sent in
 * batches, every flush interval or as soon as a full batch is waiting, and temporary failures are
 * retried. Problems that lose points go to the `onError` option instead of being thrown.
 *
 * ```ts
 * const prism = new PrismClient("https://prism.example.com", "api key")
 * prism.queuePoint({ name: "page_view", value: 1, properties: { plan: "pro" } })
 * await prism.close()
 * ```
 */
export class PrismClient {
	private readonly endpoint: string
	private readonly apiKey: string
	private readonly flushInterval: number
	private readonly maxBatchSize: number
	private readonly maxQueueSize: number
	private readonly requestTimeout: number
	private readonly maxRetries: number
	private readonly initialBackoff: number
	private readonly maxBackoff: number
	private readonly closeTimeout: number
	private readonly onError: (error: PrismError) => void
	private readonly queue: QueuedPoint[] = []
	private readonly abortController = new AbortController()
	private discardController = new AbortController()
	private readonly timer: ReturnType<typeof setInterval>
	private readonly metricsTimer: ReturnType<typeof setInterval>
	private readonly metrics: MetricRegistry
	private readonly defaultProperties: Record<string, PropertyValue>
	private sentCount = 0
	private droppedCount = 0
	private failedCount = 0
	private retriedBatchCount = 0
	private acceptedMetricCount = 0
	private overflowedMetricCount = 0
	private lastErrorAt: number | undefined
	private sending: Promise<void> = Promise.resolve()
	private closed = false
	private leavingPage = false

	/**
	 * @param baseUrl API base URL, for example `https://prism.example.com/api`
	 * @param apiKey project API key, sent in the `Authorization` header
	 */
	constructor(baseUrl: string, apiKey: string, options: PrismClientOptions = {}) {
		if (typeof baseUrl !== "string" || baseUrl === "") {
			throw new TypeError("baseUrl must be a non-empty string")
		}
		if (typeof apiKey !== "string" || apiKey === "") {
			throw new TypeError("apiKey must be a non-empty string")
		}
		this.endpoint = `${baseUrl.replace(/\/+$/, "")}/v1/ingest`
		this.apiKey = apiKey
		this.flushInterval = positive("flushInterval", options.flushInterval ?? 5000)
		this.maxBatchSize = positive("maxBatchSize", options.maxBatchSize ?? MAX_EVENTS_PER_BATCH)
		if (this.maxBatchSize > MAX_EVENTS_PER_BATCH) {
			throw new RangeError(`maxBatchSize must be at most ${MAX_EVENTS_PER_BATCH}`)
		}
		this.maxQueueSize = positive("maxQueueSize", options.maxQueueSize ?? 10_000)
		this.requestTimeout = positive("requestTimeout", options.requestTimeout ?? 10_000)
		this.maxRetries = wholeNumberAtLeastZero("maxRetries", options.maxRetries ?? 5)
		this.initialBackoff = positive("initialBackoff", options.initialBackoff ?? 500)
		this.maxBackoff = positive("maxBackoff", options.maxBackoff ?? 30_000)
		this.closeTimeout = positive("closeTimeout", options.closeTimeout ?? 10_000)
		this.defaultProperties = { ...options.defaultProperties }
		validateProperties(this.defaultProperties)
		this.onError =
			options.onError ?? ((error) => console.warn(`prism: ${error.message} (${error.reason})`))

		const metricsFlushInterval = positive("metricsFlushIntervalMs", options.metricsFlushIntervalMs ?? 10_000)
		this.metrics = new MetricRegistry(
			positive("maxSeriesPerMetric", options.maxSeriesPerMetric ?? 1000),
			(reason, message, metricName) =>
				this.report({ reason, message, statusCode: 0, pointCount: 0, pointName: metricName }),
		)

		this.timer = setInterval(() => {
			if (this.queue.length > 0) {
				void this.send()
			}
		}, this.flushInterval)
		this.metricsTimer = setInterval(() => {
			this.collectMetrics()
			if (this.queue.length > 0) {
				void this.send()
			}
		}, metricsFlushInterval)
		;(this.timer as { unref?: () => void }).unref?.() // never keep a Node process alive just for the flush timers
		;(this.metricsTimer as { unref?: () => void }).unref?.()

		globalThis.addEventListener?.("pagehide", this.handlePageHide)
		globalThis.document?.addEventListener?.("visibilitychange", this.handleVisibilityChange)
	}

	/**
	 * Queues a point for sending and returns immediately. The time of the point is taken now.
	 * Returns false, and tells `onError`, when the point was not queued: the queue is full, the
	 * client is closed or the point and the default properties together have more than 64 properties
	 *
	 * @return true when the point was queued
	 * @throws TypeError when a field has the wrong type
	 * @throws RangeError when a value breaks the ingest limits
	 */
	queuePoint(point: Point): boolean {
		const pointName = typeof point?.name === "string" ? point.name : undefined
		if (this.closed) {
			this.droppedBecause("queued_after_close", `client is closed, point '${pointName}' dropped`, pointName)
			return false
		}
		validatePoint(point)
		const actor = point.actor === undefined ? undefined : copyActor(point.actor)
		const properties = mergeProperties(this.defaultProperties, point.properties)
		if (properties === null) {
			this.droppedBecause(
				"too_many_properties",
				`point '${pointName}' has too many properties with the defaults, dropped`,
				pointName,
			)
			return false
		}
		if (this.queue.length >= this.maxQueueSize) {
			this.droppedBecause("queue_full", `queue is full, point '${pointName}' dropped`, pointName)
			return false
		}
		this.queue.push({ kind: "event", point: { ...point, actor, properties }, timestamp: new Date().toISOString() })
		if (this.queue.length >= this.maxBatchSize) {
			void this.send()
		}
		return true
	}

	/**
	 * Queues a full snapshot of one actor's traits. The snapshot replaces every trait the server holds for
	 * that actor, so send every trait the actor has each time: a trait left out is removed. The defaults
	 * are merged in like for a point, and each call gets its own UUIDv7 `trait_revision`, kept when the
	 * request is retried.
	 *
	 * @return true when the snapshot was queued, false when the client is closed or the queue is full
	 * @throws TypeError when the actor or a trait has the wrong type
	 * @throws RangeError when the actor or a trait breaks the ingest limits, `trait_revision` is given, or the snapshot has too many properties
	 */
	traits(actor: Actor, traits: Record<string, PropertyValue>): boolean {
		const copiedActor = copyActor(actor)
		if (this.closed) {
			this.droppedBecause("queued_after_close", `client is closed, traits of '${copiedActor.id}' dropped`, undefined)
			return false
		}
		validateProperties(traits)
		if (Object.hasOwn(traits, TRAIT_REVISION_KEY)) {
			throw new RangeError(`traits must not contain ${TRAIT_REVISION_KEY}, the client sets it on every snapshot`)
		}
		const merged = mergeProperties(this.defaultProperties, traits)
		if (merged === null) {
			throw new RangeError(
				`traits of '${copiedActor.id}' with the defaults have more than ${MAX_PROPERTIES_PER_EVENT} properties`,
			)
		}
		const snapshot = { ...merged, [TRAIT_REVISION_KEY]: uuidv7() }
		if (this.queue.length >= this.maxQueueSize) {
			this.droppedBecause("queue_full", `queue is full, traits of '${copiedActor.id}' dropped`, undefined)
			return false
		}
		this.queue.push({
			kind: "event",
			point: { name: TRAITS_EVENT_NAME, actor: copiedActor, properties: snapshot },
			timestamp: new Date().toISOString(),
		})
		if (this.queue.length >= this.maxBatchSize) {
			void this.send()
		}
		return true
	}

	/**
	 * Returns the counter of this name and labels, created on first use. Calls with the same name
	 * and labels share one value; its increase is sent every metrics flush interval. A bad name is
	 * dropped with a warning to `onError`; bad labels throw.
	 *
	 * @throws TypeError when the labels are not an object of strings
	 * @throws RangeError when a label breaks a limit
	 */
	counter(name: string, labels?: Record<string, string>): Counter {
		return this.metrics.counter(name, labels)
	}

	/** Returns the gauge of this name and labels; its last value is sent every metrics flush interval once set. */
	gauge(name: string, labels?: Record<string, string>): Gauge {
		return this.metrics.gauge(name, labels)
	}

	/** Returns the histogram of this name and labels; its observations are sent as buckets every metrics flush interval. */
	histogram(name: string, labels?: Record<string, string>): Histogram {
		return this.metrics.histogram(name, labels)
	}

	/** A snapshot of the counters; later activity does not change a returned object. */
	stats(): PrismStats {
		return Object.freeze({
			queued: this.queue.length,
			sent: this.sentCount,
			dropped: this.droppedCount,
			failed: this.failedCount,
			retriedBatches: this.retriedBatchCount,
			acceptedMetrics: this.acceptedMetricCount,
			overflowedMetrics: this.overflowedMetricCount,
			lastErrorAt: this.lastErrorAt,
		})
	}

	/**
	 * Sends everything queued so far, together with the metrics aggregated since the last flush,
	 * and resolves when it is done, including retries. Never rejects.
	 */
	flush(): Promise<void> {
		this.collectMetrics()
		return this.send()
	}

	/**
	 * Drops everything queued and cancels the requests in flight, including their retries. Used when
	 * the people behind the points withdraw consent, so nothing is reported to `onError`: the drop is
	 * intended. The client stays usable for new points afterwards.
	 *
	 * @return how many queued items were dropped before they were sent
	 */
	discardQueued(): number {
		const discarded = this.queue.splice(0).length
		const cancelled = this.discardController
		this.discardController = new AbortController()
		cancelled.abort()
		return discarded
	}

	private send(): Promise<void> {
		this.sending = this.sending.then(() => this.sendQueued())
		return this.sending
	}

	/**
	 * Sends what is queued, waiting at most `closeTimeout`, then stops the timer. Points that could
	 * not be sent in time are reported to `onError`. Calling it again does nothing.
	 */
	async close(): Promise<void> {
		if (this.closed) {
			return
		}
		this.closed = true
		clearInterval(this.timer)
		clearInterval(this.metricsTimer)
		globalThis.removeEventListener?.("pagehide", this.handlePageHide)
		globalThis.document?.removeEventListener?.("visibilitychange", this.handleVisibilityChange)
		const abortTimer = setTimeout(() => this.abortController.abort(), this.closeTimeout)
		try {
			await this.flush()
		} finally {
			clearTimeout(abortTimer)
		}
		this.abandonQueued()
	}

	private collectMetrics(): void {
		for (const metric of this.metrics.collect()) {
			if (this.queue.length >= this.maxQueueSize) {
				this.droppedBecause("queue_full", `queue is full, metric '${metric.name}' dropped`, metric.name)
				continue
			}
			this.queue.push({ kind: "metric", metric })
		}
		if (this.queue.length >= this.maxBatchSize) {
			void this.send()
		}
	}

	private readonly handlePageHide = (): void => {
		this.leavingPage = true
		void this.flush()
	}

	private readonly handleVisibilityChange = (): void => {
		if (globalThis.document?.visibilityState === "hidden") {
			this.leavingPage = true
			void this.flush()
		} else {
			this.leavingPage = false
		}
	}

	private async sendQueued(): Promise<void> {
		while (this.queue.length > 0 && !this.abortController.signal.aborted) {
			await this.sendBatch(this.takeBatch())
		}
	}

	/**
	 * Removes the next items from the queue for one request: at most `maxBatchSize` items together, and
	 * few enough that the encoded body stays within `MAX_BATCH_BYTES`. The first item is always taken, so
	 * an item that is too large on its own is still sent and the server answers for it.
	 */
	private takeBatch(): QueuedPoint[] {
		let bytes = 0
		let count = 0
		while (count < this.queue.length && count < this.maxBatchSize) {
			const itemBytes = encodedByteLength(JSON.stringify(toWire(this.queue[count]!)))
			if (count > 0 && bytes + itemBytes > ITEM_BYTES_BUDGET) {
				break
			}
			bytes += itemBytes
			count++
		}
		return this.queue.splice(0, count)
	}

	private async sendBatch(batch: QueuedPoint[]): Promise<void> {
		const eventItems = batch.filter((item) => item.kind === "event")
		const events = batch.flatMap((item) => (item.kind === "event" ? [toEvent(item)] : []))
		const metrics = batch.flatMap((item) => (item.kind === "metric" ? [item.metric] : []))
		const batchId = crypto.randomUUID()
		const discardSignal = this.discardController.signal
		for (let attempt = 0; ; attempt++) {
			const body = JSON.stringify({
				batch_id: batchId,
				sent_at: new Date().toISOString(),
				events,
				metrics: metrics.length > 0 ? metrics : undefined,
			} satisfies IngestRequest)
			let statusCode = 0
			let cause: unknown
			try {
				const response = await fetch(this.endpoint, {
					method: "POST",
					headers: {
						"Content-Type": "application/json",
						Authorization: `Bearer ${this.apiKey}`,
					},
					body,
					keepalive: this.leavingPage && encodedByteLength(body) <= KEEPALIVE_BODY_LIMIT,
					signal: AbortSignal.any([
						this.abortController.signal,
						discardSignal,
						AbortSignal.timeout(this.requestTimeout),
					]),
				})
				if (response.ok) {
					const result = parseIngestResponse(await response.text())
					if (result === undefined) {
						this.report({
							reason: "batch_rejected",
							message: `server answered ${response.status} without an ingest response from ${this.endpoint}: this does not look like a Prism ingest response; check the configured endpoint URL`,
							statusCode: response.status,
							pointCount: batch.length,
						})
						return
					}
					const rejected = this.reportRejected(eventItems, metrics, result)
					this.sentCount += batch.length - rejected
					this.acceptedMetricCount += result.accepted_metrics
					this.overflowedMetricCount += result.overflowed_metrics
					return
				}
				statusCode = response.status
				cause = await readFailure(response)
			} catch (error) {
				if (this.abortController.signal.aborted) {
					this.reportClosed(batch.length)
					return
				}
				if (discardSignal.aborted) {
					return
				}
				cause = error
			}
			if (!isRetryable(statusCode)) {
				this.report({
					reason: "batch_rejected",
					message: `server rejected the batch with status ${statusCode} from ${this.endpoint}${describeProblem(cause)}`,
					statusCode,
					pointCount: batch.length,
					cause,
				})
				return
			}
			if (attempt >= this.maxRetries) {
				this.report({
					reason: "retries_exhausted",
					message: `gave up after ${attempt + 1} attempts`,
					statusCode,
					pointCount: batch.length,
					cause,
				})
				return
			}
			if (attempt === 0) {
				this.retriedBatchCount++
			}
			const cancelSignal = AbortSignal.any([this.abortController.signal, discardSignal])
			if (!(await this.sleepBeforeRetry(attempt, cancelSignal))) {
				if (!discardSignal.aborted) {
					this.reportClosed(batch.length)
				}
				return
			}
		}
	}

	private droppedBecause(reason: PrismErrorReason, message: string, pointName: string | undefined): void {
		this.report({ reason, message, statusCode: 0, pointCount: 1, pointName })
	}

	/**
	 * Waits the jittered backoff for an attempt.
	 *
	 * @return false when `cancelSignal` fired first
	 */
	private sleepBeforeRetry(attempt: number, cancelSignal: AbortSignal): Promise<boolean> {
		const capped = Math.min(this.maxBackoff, this.initialBackoff * 2 ** Math.min(attempt, 20))
		const jittered = capped / 2 + Math.random() * (capped / 2)
		return new Promise((resolve) => {
			if (cancelSignal.aborted) {
				resolve(false)
				return
			}
			const onAbort = () => {
				clearTimeout(timeout)
				resolve(false)
			}
			const timeout = setTimeout(() => {
				cancelSignal.removeEventListener("abort", onAbort)
				resolve(true)
			}, jittered)
			cancelSignal.addEventListener("abort", onAbort, { once: true })
		})
	}

	private reportRejected(
		eventItems: QueuedPoint[],
		metrics: IngestMetric[],
		response: IngestResponse,
	): number {
		const eventRejections = response.rejected
		for (const rejected of eventRejections) {
			const name =
				rejected.index !== undefined ? pointName(eventItems[rejected.index]) : undefined
			this.report({
				reason: "point_rejected",
				message: `point '${name ?? "unknown"}' rejected: ${rejected.code}: ${rejected.message}`,
				statusCode: 0,
				pointCount: 1,
				pointName: name,
			})
		}
		const metricRejections = response.rejected_metrics
		for (const rejected of metricRejections) {
			const name = rejected.index !== undefined ? metrics[rejected.index]?.name : undefined
			this.report({
				reason: "point_rejected",
				message: `metric '${name ?? "unknown"}' rejected: ${rejected.code}: ${rejected.message}`,
				statusCode: 0,
				pointCount: 1,
				pointName: name,
			})
		}
		return eventRejections.length + metricRejections.length
	}

	private abandonQueued(): void {
		const abandoned = this.queue.splice(0)
		if (abandoned.length > 0) {
			this.reportClosed(abandoned.length)
		}
	}

	private reportClosed(pointCount: number): void {
		this.report({
			reason: "closed",
			message: "client closed before the points could be sent",
			statusCode: 0,
			pointCount,
		})
	}

	private report(error: PrismError): void {
		if (NOT_QUEUED_REASONS.has(error.reason)) {
			this.droppedCount += error.pointCount
		} else {
			this.failedCount += error.pointCount
		}
		this.lastErrorAt = Date.now()
		try {
			this.onError(error)
		} catch (listenerFailure) {
			console.warn("prism: error listener failed", listenerFailure)
		}
	}
}

function pointName(item: QueuedPoint | undefined): string | undefined {
	return item?.kind === "event" ? item.point.name : undefined
}

function toWire(item: QueuedPoint): IngestEvent | IngestMetric {
	return item.kind === "metric" ? item.metric : toEvent(item)
}

function toEvent(item: { point: Point; timestamp: string }): IngestEvent {
	const { point, timestamp } = item
	const properties = point.properties
	return {
		event_name: point.name,
		timestamp,
		value: point.value,
		actor_kind: point.actor?.kind,
		actor_id: point.actor?.id,
		properties: properties !== undefined && Object.keys(properties).length > 0 ? properties : undefined,
	}
}

function encodedByteLength(text: string): number {
	return textEncoder.encode(text).length
}

function isRetryable(statusCode: number): boolean {
	return statusCode === 0 || statusCode === 429 || statusCode >= 500
}

function wholeNumberAtLeastZero(name: string, optionValue: number): number {
	if (!Number.isInteger(optionValue) || optionValue < 0) {
		throw new RangeError(`${name} must be a whole number of 0 or more`)
	}
	return optionValue
}

function positive(name: string, optionValue: number): number {
	if (!Number.isFinite(optionValue) || optionValue <= 0) {
		throw new RangeError(`${name} must be a positive number`)
	}
	return optionValue
}

/**
 * Parses the body of a 2xx ingest response.
 *
 * @return the response, or `undefined` when the body is not JSON or lacks the fields the client reads
 */
function parseIngestResponse(text: string): IngestResponse | undefined {
	let parsed: unknown
	try {
		parsed = JSON.parse(text)
	} catch {
		return undefined
	}
	if (typeof parsed !== "object" || parsed === null) {
		return undefined
	}
	const candidate = parsed as Partial<IngestResponse>
	const complete =
		typeof candidate.accepted_metrics === "number" &&
		typeof candidate.overflowed_metrics === "number" &&
		Array.isArray(candidate.rejected) &&
		Array.isArray(candidate.rejected_metrics)
	return complete ? (candidate as IngestResponse) : undefined
}

const MAX_BODY_EXCERPT = 300

interface FailedResponse {
	contentType: string | null
	text: string
	problem?: { code?: unknown; detail?: unknown }
}

async function readFailure(response: Response): Promise<FailedResponse> {
	const contentType = response.headers.get("content-type")
	const text = await response.text()
	let problem: FailedResponse["problem"]
	try {
		const parsed: unknown = JSON.parse(text)
		if (parsed !== null && typeof parsed === "object") {
			problem = parsed as FailedResponse["problem"]
		}
	} catch {
		// Error pages are often not JSON; describeProblem quotes the body instead.
	}
	return { contentType, text, problem }
}

function describeProblem(cause: unknown): string {
	if (cause === null || typeof cause !== "object" || !("text" in cause)) {
		return cause instanceof Error ? `: ${cause.message}` : ""
	}
	const { contentType, text, problem } = cause as FailedResponse
	const code = problem?.code
	const detail = problem?.detail
	const codeText = typeof code === "string" ? `: ${code}` : ""
	const detailText = typeof detail === "string" && detail.length > 0 ? `: ${detail}` : ""
	if (codeText || detailText) {
		return codeText + detailText
	}
	const trimmed = text.trim()
	const excerpt =
		trimmed.length === 0
			? "empty body"
			: trimmed.length > MAX_BODY_EXCERPT
				? `${trimmed.slice(0, MAX_BODY_EXCERPT)}...`
				: trimmed
	return ` (content type: ${contentType ?? "none"}): ${excerpt} - this does not look like a Prism ingest response; check the configured endpoint URL`
}
