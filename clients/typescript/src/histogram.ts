import { MAX_HISTOGRAM_BUCKETS } from "./limits.ts"

/** Ratio between neighbouring bucket boundaries; part of the wire format, never change it. */
export const HISTOGRAM_GAMMA = 1.02

const LN_GAMMA = Math.log(HISTOGRAM_GAMMA)

/** Index of the bucket holding a positive value: the smallest `i` with `gamma^i >= value`. */
export function bucketIndex(value: number): number {
	return Math.ceil(Math.log(value) / LN_GAMMA)
}

/** The value a bucket stands for, within 1% of every value inside it. */
export function representativeValue(index: number): number {
	return (2 * HISTOGRAM_GAMMA ** index) / (HISTOGRAM_GAMMA + 1)
}

/**
 * Folds the lowest buckets into the lowest bucket that is kept, so at most `maxBuckets` remain.
 * Accuracy is lost only for the smallest values, which is what latency style metrics tolerate.
 */
export function collapseBuckets(
	buckets: ReadonlyMap<number, number>,
	maxBuckets: number = MAX_HISTOGRAM_BUCKETS,
): Map<number, number> {
	if (buckets.size <= maxBuckets) {
		return new Map(buckets)
	}
	const indexes = [...buckets.keys()].sort((first, second) => first - second)
	const lowestKept = indexes[indexes.length - maxBuckets]!
	const collapsed = new Map<number, number>()
	let folded = 0
	for (const index of indexes) {
		const count = buckets.get(index)!
		if (index <= lowestKept) {
			folded += count
		} else {
			collapsed.set(index, count)
		}
	}
	collapsed.set(lowestKept, folded)
	return collapsed
}

/** What one histogram series observed during one window. */
export interface HistogramSnapshot {
	count: number
	sum: number
	min: number
	max: number
	zero: number
	buckets: Map<number, number>
}

/** Accumulates observations into the fixed bucket scheme. */
export class HistogramState {
	private count = 0
	private sum = 0
	private min = Infinity
	private max = -Infinity
	private zero = 0
	private buckets = new Map<number, number>()

	record(value: number): void {
		this.count++
		this.sum += value
		this.min = Math.min(this.min, value)
		this.max = Math.max(this.max, value)
		if (value <= 0) {
			this.zero++
			return
		}
		const index = bucketIndex(value)
		this.buckets.set(index, (this.buckets.get(index) ?? 0) + 1)
	}

	/** Returns what was recorded since the last call and starts over, or `undefined` when nothing was. */
	takeSnapshot(): HistogramSnapshot | undefined {
		if (this.count === 0) {
			return undefined
		}
		const snapshot: HistogramSnapshot = {
			count: this.count,
			sum: this.sum,
			min: this.min,
			max: this.max,
			zero: this.zero,
			buckets: collapseBuckets(this.buckets),
		}
		this.count = 0
		this.sum = 0
		this.min = Infinity
		this.max = -Infinity
		this.zero = 0
		this.buckets = new Map()
		return snapshot
	}
}
