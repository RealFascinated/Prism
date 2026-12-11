export type SchedulerTask = {
	/** Read when a slot frees up, so priorities follow scrolling; the lowest value runs first. */
	priority: () => number
	signal?: AbortSignal
}

type Queued = {
	task: SchedulerTask
	start: () => void
	cancel: (reason: unknown) => void
}

export type Scheduler = {
	run: <T>(
		task: SchedulerTask,
		work: (signal: AbortSignal | undefined) => Promise<T>
	) => Promise<T>
	/** Tasks waiting for a slot, for tests and diagnostics. */
	queued: () => number
}

/**
 * Runs at most `concurrency` tasks at once and starts the waiting task with the lowest priority first
 * (ties keep arrival order). A task aborted while it waits never starts and rejects with the abort reason.
 */
export function createScheduler(concurrency: number): Scheduler {
	const waiting: Queued[] = []
	let running = 0

	const pump = () => {
		while (running < concurrency && waiting.length > 0) {
			let bestIndex = 0
			let bestPriority = waiting[0].task.priority()
			for (let index = 1; index < waiting.length; index++) {
				const priority = waiting[index].task.priority()
				if (priority < bestPriority) {
					bestPriority = priority
					bestIndex = index
				}
			}
			const [next] = waiting.splice(bestIndex, 1)
			next.start()
		}
	}

	return {
		queued: () => waiting.length,
		run: (task, work) =>
			new Promise((resolve, reject) => {
				if (task.signal?.aborted) {
					reject(task.signal.reason)
					return
				}
				const entry: Queued = {
					task,
					start: () => {
						task.signal?.removeEventListener("abort", onAbort)
						running++
						work(task.signal)
							.then(resolve, reject)
							.finally(() => {
								running--
								pump()
							})
					},
					cancel: reject,
				}
				const onAbort = () => {
					const index = waiting.indexOf(entry)
					if (index !== -1) {
						waiting.splice(index, 1)
						entry.cancel(task.signal?.reason)
					}
				}
				task.signal?.addEventListener("abort", onAbort, { once: true })
				waiting.push(entry)
				pump()
			}),
	}
}

/** Panel queries running at once; the browser allows about six connections per host over HTTP/1.1 anyway. */
export const panelQueryConcurrency = 6

export const panelScheduler = createScheduler(panelQueryConcurrency)

/**
 * Where a panel's query sits in the queue: panels known to be on screen first, then the rest,
 * each group top to bottom and left to right. A panel whose visibility isn't known yet counts as visible.
 */
export function panelPriority(
	grid: { x: number; y: number },
	visible: boolean | undefined
): number {
	return (visible === false ? 1_000_000 : 0) + grid.y * 100 + grid.x
}

/**
 * A refresh interval nudged by a fixed amount per panel, so panels sharing one interval do not all
 * refetch on the same tick.
 */
export function staggeredInterval(
	intervalMs: number,
	panelId: string,
	spreadMs = Math.min(1000, intervalMs / 10)
): number {
	let hash = 0
	for (let index = 0; index < panelId.length; index++) {
		hash = (hash * 31 + panelId.charCodeAt(index)) >>> 0
	}
	return intervalMs + Math.floor((hash % 1000) * (spreadMs / 1000))
}
