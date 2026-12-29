/** What one batched item came back with: its value, or the error that failed only that item. */
export type BatchOutcome<TOutput> =
	{ ok: true; value: TOutput } | { ok: false; error: unknown }

type Pending<TInput, TOutput> = {
	input: TInput
	signal: AbortSignal | undefined
	settled: boolean
	resolve: (value: TOutput) => void
	reject: (reason: unknown) => void
}

type BatcherOptions<TInput, TOutput> = {
	/** Sends the inputs as one request and answers one outcome per input, in order. Rejecting fails every item. */
	run: (
		inputs: TInput[],
		signal: AbortSignal
	) => Promise<BatchOutcome<TOutput>[]>
	/** How long a call waits for others to join its batch. */
	windowMs: number
	maxSize: number
	/** What an input adds to the size of the request body. */
	bytesOf: (input: TInput) => number
	/** The most bytes the inputs of one batch add up to. An input that is larger on its own is sent alone. */
	maxBytes: number
}

/**
 * Coalesces calls made within `windowMs` of each other into one `run`, split at `maxSize` and `maxBytes`. A call that
 * is aborted before its batch is sent is left out, and one aborted afterwards rejects alone; the request itself is
 * aborted only once every call in it is.
 */
export function createBatcher<TInput, TOutput>({
	run,
	windowMs,
	maxSize,
	bytesOf,
	maxBytes,
}: BatcherOptions<TInput, TOutput>) {
	let queue: Pending<TInput, TOutput>[] = []
	let timer: ReturnType<typeof setTimeout> | undefined

	const send = (batch: Pending<TInput, TOutput>[]) => {
		const controller = new AbortController()
		let live = batch.length
		const settle = (entry: Pending<TInput, TOutput>, action: () => void) => {
			if (entry.settled) {
				return
			}
			entry.settled = true
			action()
			live--
			if (live === 0) {
				controller.abort()
			}
		}
		for (const entry of batch) {
			entry.signal?.addEventListener(
				"abort",
				() => settle(entry, () => entry.reject(entry.signal?.reason)),
				{ once: true }
			)
		}
		run(
			batch.map((entry) => entry.input),
			controller.signal
		).then(
			(outcomes) =>
				batch.forEach((entry, index) =>
					settle(entry, () => {
						const outcome = outcomes[index]
						if (outcome.ok) {
							entry.resolve(outcome.value)
						} else {
							entry.reject(outcome.error)
						}
					})
				),
			(error: unknown) =>
				batch.forEach((entry) => settle(entry, () => entry.reject(error)))
		)
	}

	const flush = () => {
		timer = undefined
		const waiting = queue.filter((entry) => !entry.settled)
		queue = []
		let batch: Pending<TInput, TOutput>[] = []
		let batchBytes = 0
		for (const entry of waiting) {
			const bytes = bytesOf(entry.input)
			if (
				batch.length > 0 &&
				(batch.length === maxSize || batchBytes + bytes > maxBytes)
			) {
				send(batch)
				batch = []
				batchBytes = 0
			}
			batch.push(entry)
			batchBytes += bytes
		}
		if (batch.length > 0) {
			send(batch)
		}
	}

	return {
		load: (input: TInput, signal?: AbortSignal): Promise<TOutput> =>
			new Promise((resolve, reject) => {
				if (signal?.aborted) {
					reject(signal.reason)
					return
				}
				const entry: Pending<TInput, TOutput> = {
					input,
					signal,
					settled: false,
					resolve,
					reject,
				}
				signal?.addEventListener(
					"abort",
					() => {
						if (!entry.settled && queue.includes(entry)) {
							entry.settled = true
							reject(signal.reason)
						}
					},
					{ once: true }
				)
				queue.push(entry)
				timer ??= setTimeout(flush, windowMs)
			}),
	}
}
