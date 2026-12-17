import { HistogramState } from "./histogram.ts"
import {
	MAX_LABEL_KEY_LENGTH,
	MAX_LABEL_VALUE_LENGTH,
	MAX_METRIC_LABELS,
	MAX_NAME_LENGTH,
	MAX_METRIC_WINDOW_MS,
	METRIC_NAME_PATTERN,
	OVERFLOW_LABEL_KEY,
} from "./limits.ts"
import type { IngestMetric, MetricKind } from "./wire.ts"

export type MetricWarningReason = "invalid_metric" | "metric_series_overflow"

export type MetricWarn = (reason: MetricWarningReason, message: string, metricName: string) => void

/** Adds up increases; sent as the increase since the last flush. */
export class Counter {
	private total = 0

	constructor(
		private readonly name: string,
		private readonly warn: MetricWarn | undefined,
	) {}

	/** Adds `amount` (default 1). A negative or non-finite amount is ignored with a warning. */
	add(amount = 1): void {
		if (typeof amount !== "number" || !Number.isFinite(amount) || amount < 0) {
			this.warn?.("invalid_metric", `counter '${this.name}' ignores a negative or non-finite amount`, this.name)
			return
		}
		this.total += amount
	}

	/** @internal */
	take(): number {
		const total = this.total
		this.total = 0
		return total
	}
}

/** Holds the last value that was set; sent every window once it has been set. */
export class Gauge {
	private current: number | undefined

	constructor(
		private readonly name: string,
		private readonly warn: MetricWarn | undefined,
	) {}

	/** Sets the value. A non-finite value is ignored with a warning. */
	set(value: number): void {
		if (typeof value !== "number" || !Number.isFinite(value)) {
			this.warn?.("invalid_metric", `gauge '${this.name}' ignores a non-finite value`, this.name)
			return
		}
		this.current = value
	}

	/** @internal */
	value(): number | undefined {
		return this.current
	}
}

/** Collects observations into fixed buckets; sent as the buckets of one window. */
export class Histogram {
	/** @internal */
	readonly state = new HistogramState()

	constructor(
		private readonly name: string,
		private readonly warn: MetricWarn | undefined,
	) {}

	/** Records one observation. A non-finite value is ignored with a warning. */
	record(value: number): void {
		if (typeof value !== "number" || !Number.isFinite(value)) {
			this.warn?.("invalid_metric", `histogram '${this.name}' ignores a non-finite value`, this.name)
			return
		}
		this.state.record(value)
	}

	/** Starts a stopwatch; the returned function records the milliseconds since the start and returns them. */
	startTimer(): () => number {
		const startedAt = performance.now()
		return () => {
			const elapsed = performance.now() - startedAt
			this.record(elapsed)
			return elapsed
		}
	}

	/** Runs `work` and records how many milliseconds it took, also when it throws or its promise rejects. */
	time<T>(work: () => T): T {
		const stop = this.startTimer()
		let result: T
		try {
			result = work()
		} catch (error) {
			stop()
			throw error
		}
		if (result instanceof Promise) {
			return result.finally(stop) as T
		}
		stop()
		return result
	}
}

type Instrument = Counter | Gauge | Histogram

interface Family {
	kind: MetricKind
	series: Map<string, { labels: Record<string, string>; instrument: Instrument }>
}

const MAX_REMEMBERED_WARNINGS = 200

/** Holds every series of a client and turns them into one wire point per series and window. */
export class MetricRegistry {
	private readonly families = new Map<string, Family>()
	private readonly warned = new Set<string>()
	private windowStart: number

	constructor(
		private readonly maxSeriesPerMetric: number,
		private readonly onWarning: MetricWarn,
		now: number = Date.now(),
	) {
		this.windowStart = now
	}

	counter(name: string, labels?: Record<string, string>): Counter {
		return this.instrument("counter", name, labels, (metricName, warn) => new Counter(metricName, warn)) as Counter
	}

	gauge(name: string, labels?: Record<string, string>): Gauge {
		return this.instrument("gauge", name, labels, (metricName, warn) => new Gauge(metricName, warn)) as Gauge
	}

	histogram(name: string, labels?: Record<string, string>): Histogram {
		return this.instrument("histogram", name, labels, (metricName, warn) => new Histogram(metricName, warn)) as Histogram
	}

	/**
	 * Returns one point per series that has something to report since the previous call and
	 * resets the counters and histograms. The window never exceeds one hour.
	 */
	collect(end: number = Date.now()): IngestMetric[] {
		const start = Math.max(this.windowStart, end - MAX_METRIC_WINDOW_MS)
		const windowEnd = Math.max(end, start + 1)
		this.windowStart = windowEnd
		const points: IngestMetric[] = []
		for (const [name, family] of this.families) {
			for (const { labels, instrument } of family.series.values()) {
				const base = { name, kind: family.kind, labels, start, end: windowEnd }
				if (instrument instanceof Counter) {
					const value = instrument.take()
					if (value > 0) {
						points.push({ ...base, value })
					}
				} else if (instrument instanceof Gauge) {
					const value = instrument.value()
					if (value !== undefined) {
						points.push({ ...base, value })
					}
				} else {
					const snapshot = instrument.state.takeSnapshot()
					if (snapshot !== undefined) {
						const buckets: Record<string, number> = {}
						for (const [index, count] of snapshot.buckets) {
							buckets[String(index)] = count
						}
						points.push({ ...base, histogram: { ...snapshot, buckets } })
					}
				}
			}
		}
		return points
	}

	private instrument(
		kind: MetricKind,
		name: string,
		labels: Record<string, string> | undefined,
		create: (name: string, warn: MetricWarn | undefined) => Instrument,
	): Instrument {
		const warn: MetricWarn = (reason, message, metricName) => this.warnOnce(`${reason}:${message}`, reason, message, metricName)
		if (typeof name !== "string" || name.length > MAX_NAME_LENGTH || !METRIC_NAME_PATTERN.test(name)) {
			this.warnOnce(`name:${name}`, "invalid_metric", `invalid metric name '${name}': use letters, digits, '_' and '.', not starting with a digit, at most 128 characters`, String(name))
			return create(String(name), undefined)
		}
		let family = this.families.get(name)
		if (family === undefined) {
			family = { kind, series: new Map() }
			this.families.set(name, family)
		} else if (family.kind !== kind) {
			this.warnOnce(`kind:${name}:${kind}`, "invalid_metric", `metric '${name}' is already a ${family.kind}, not a ${kind}`, name)
			return create(name, undefined)
		}
		const checked = this.checkLabels(name, labels)
		if (checked === undefined) {
			return create(name, undefined)
		}
		const key = JSON.stringify(Object.entries(checked).sort(([first], [second]) => (first < second ? -1 : first > second ? 1 : 0)))
		const existing = family.series.get(key)
		if (existing !== undefined) {
			return existing.instrument
		}
		if (family.series.size >= this.maxSeriesPerMetric) {
			this.warnOnce(
				`overflow:${name}`,
				"metric_series_overflow",
				`metric '${name}' already has ${this.maxSeriesPerMetric} label sets, new ones are dropped and their values are not sent`,
				name,
			)
			return create(name, undefined)
		}
		const series = { labels: checked, instrument: create(name, warn) }
		family.series.set(key, series)
		return series.instrument
	}

	/**
	 * Keeps the usable labels of a series. Returns `undefined` when the label set uses the reserved
	 * overflow key, so the series is refused instead of being recorded under a label the server owns.
	 */
	private checkLabels(name: string, labels: Record<string, string> | undefined): Record<string, string> | undefined {
		if (labels === undefined || labels === null) {
			return {}
		}
		if (typeof labels !== "object" || Array.isArray(labels)) {
			this.warnOnce(`labels:${name}`, "invalid_metric", `labels of metric '${name}' must be an object of strings, ignored`, name)
			return {}
		}
		if (Object.hasOwn(labels, OVERFLOW_LABEL_KEY)) {
			this.warnOnce(
				`reserved:${name}`,
				"invalid_metric",
				`label '${OVERFLOW_LABEL_KEY}' of metric '${name}' is reserved for the server, the series is not recorded`,
				name,
			)
			return undefined
		}
		const kept: Record<string, string> = {}
		let count = 0
		for (const [key, labelValue] of Object.entries(labels)) {
			if (key === "" || key.length > MAX_LABEL_KEY_LENGTH) {
				this.warnOnce(`label:${name}:${key}`, "invalid_metric", `label key '${key}' of metric '${name}' is empty or longer than ${MAX_LABEL_KEY_LENGTH} characters, dropped`, name)
				continue
			}
			if (typeof labelValue !== "string" || labelValue.length > MAX_LABEL_VALUE_LENGTH) {
				this.warnOnce(`label:${name}:${key}`, "invalid_metric", `label '${key}' of metric '${name}' must be a string of at most ${MAX_LABEL_VALUE_LENGTH} characters, dropped`, name)
				continue
			}
			if (count >= MAX_METRIC_LABELS) {
				this.warnOnce(`labelcount:${name}`, "invalid_metric", `metric '${name}' has more than ${MAX_METRIC_LABELS} labels, the extra ones are dropped`, name)
				break
			}
			kept[key] = labelValue
			count++
		}
		return kept
	}

	private warnOnce(key: string, reason: MetricWarningReason, message: string, metricName: string): void {
		if (this.warned.has(key) || this.warned.size >= MAX_REMEMBERED_WARNINGS) {
			return
		}
		this.warned.add(key)
		this.onWarning(reason, message, metricName)
	}
}
