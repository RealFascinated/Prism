import { Actor } from "./actor.ts"
import { PrismClient, type PrismClientOptions } from "./client.ts"
import type { Point, PropertyValue } from "./point.ts"

const ACTOR_KIND = "web"
const OPTED_IN = "in"
const OPTED_OUT = "out"
const DEFAULT_HEARTBEAT_MS = 15_000
const DEFAULT_IDLE_MS = 60_000
const MAX_PATH_LENGTH = 1024
const MAX_UTM_SOURCE_LENGTH = 128
const INTERACTION_EVENTS = ["pointerdown", "keydown", "scroll", "wheel"] as const

/** Options for `startBrowser`. */
export interface BrowserTrackerOptions {
	/** Prism API base URL, for example `https://prism.example.com/api`. */
	baseUrl: string
	/** PUBLIC project key. Its allowed origins must include the origin of the page. */
	apiKey: string
	/** Names the storage keys and locks, so several projects on one domain never share an identifier. */
	namespace: string
	/** Milliseconds between heartbeats of the visible tab. Default 15000. */
	heartbeatMs?: number
	/** Milliseconds without a trusted interaction before heartbeats pause. Default 60000. */
	idleMs?: number
	/** How long points wait before they are sent, see `PrismClientOptions.flushInterval`. Default 5000. */
	flushInterval?: number
	/** Called for every problem that loses points, see `PrismClientOptions.onError`. */
	onError?: PrismClientOptions["onError"]
}

/** Options for `BrowserTracker.pageView`. */
export interface PageViewOptions {
	/** Campaign source from the page's own marketing link, printable text of at most 128 characters. */
	utmSource?: string
}

/**
 * Browser APIs the tracker uses. `window` and `document` provide the events, `storage` and `locks`
 * the persistence and single-owner coordination; the clock is injected so tests control time.
 */
export interface BrowserEnvironment {
	storage: Pick<Storage, "getItem" | "setItem" | "removeItem">
	locks: Pick<LockManager, "request">
	document: Pick<Document, "visibilityState"> & EventTarget
	window: EventTarget
	/** Runs `callback` once after `delayMs` and returns a function that cancels it. */
	setTimer(callback: () => void, delayMs: number): () => void
	createId(): string
}

/**
 * Starts tracking this visitor in the current tab. Nothing is sent before this is called, and it
 * refuses to run without localStorage, Web Locks and `crypto.randomUUID`: a visitor is never tracked
 * without an identifier that survives a reload.
 *
 * @return the tracker of this tab, which must be stopped when the page no longer tracks
 * @throws Error (rejected promise) when the page has no usable storage, locks or random ids, or the options are invalid
 */
export async function startBrowser(options: BrowserTrackerOptions): Promise<BrowserTracker> {
	return openBrowserTracker(currentBrowserEnvironment(), options)
}

/**
 * Starts a tracker with the given browser environment. `startBrowser` passes the real page; tests
 * pass fakes.
 *
 * @throws TypeError when an option has the wrong type
 * @throws RangeError when an option is out of range
 * @throws Error when the environment cannot store the visitor's identifier
 */
export async function openBrowserTracker(
	environment: BrowserEnvironment,
	options: BrowserTrackerOptions,
): Promise<BrowserTracker> {
	if (typeof options.namespace !== "string" || options.namespace.trim() === "") {
		throw new RangeError("namespace must be a non-blank string")
	}
	const heartbeatMs = assertPositive("heartbeatMs", options.heartbeatMs ?? DEFAULT_HEARTBEAT_MS)
	const idleMs = assertPositive("idleMs", options.idleMs ?? DEFAULT_IDLE_MS)
	const client = new PrismClient(options.baseUrl, options.apiKey, {
		flushInterval: options.flushInterval,
		onError: options.onError,
	})
	const tracker = new BrowserTracker(client, environment, options.namespace, heartbeatMs, idleMs)
	try {
		await tracker.start()
	} catch (error) {
		await tracker.stop()
		throw error
	}
	return tracker
}

/**
 * One visitor's tracker in one browser tab. Several tabs of a visitor share one identifier, and only
 * the visible tab that is not idle sends heartbeats, so a visit is counted once. Points are sent by the
 * `PrismClient` underneath, which flushes them when the page is hidden.
 */
export class BrowserTracker {
	private readonly identityKey: string
	private readonly consentKey: string
	private readonly identityLock: string
	private readonly heartbeatLock: string
	private readonly detachers: Array<() => void> = []
	private currentActor: Actor | null = null
	private stopped = false
	private idle = false
	private heartbeatOwner: AbortController | undefined
	private cancelHeartbeat: (() => void) | undefined
	private cancelIdle: (() => void) | undefined

	/**
	 * @param client the client that sends this tab's points
	 * @param environment browser APIs, see `BrowserEnvironment`
	 * @param namespace prefix of the storage keys and lock names
	 * @param heartbeatMs milliseconds between heartbeats of the owning tab
	 * @param idleMs milliseconds without a trusted interaction before heartbeats pause
	 */
	constructor(
		private readonly client: PrismClient,
		private readonly environment: BrowserEnvironment,
		namespace: string,
		private readonly heartbeatMs: number,
		private readonly idleMs: number,
	) {
		this.identityKey = `prism:${namespace}:identity`
		this.consentKey = `prism:${namespace}:consent`
		this.identityLock = `prism:${namespace}:identity`
		this.heartbeatLock = `prism:${namespace}:heartbeat`
	}

	/** The visitor this tab tracks, or `null` while the visitor has opted out or the tracker is stopped. */
	get actor(): Actor | null {
		return this.currentActor
	}

	/**
	 * Records a page view of the visible path. The query string and fragment are cut off before
	 * anything is stored, so only the path is sent.
	 *
	 * @return true when the point was queued; false when the visitor has opted out or the tracker is stopped
	 * @throws TypeError when the path does not start with `/`
	 * @throws RangeError when the path or the campaign source is too long or not printable
	 */
	pageView(path: string, options: PageViewOptions = {}): boolean {
		const properties: Record<string, PropertyValue> = { path: visiblePath(path) }
		if (options.utmSource !== undefined) {
			properties.utm_source = printableUtmSource(options.utmSource)
		}
		return this.track({ name: "page_view", properties })
	}

	/**
	 * Queues a point for this visitor. The point carries no actor of its own: the tracker adds the
	 * visitor, so nothing is recorded after an opt-out.
	 *
	 * @return true when the point was queued
	 */
	track(point: Omit<Point, "actor">): boolean {
		if (this.currentActor === null) {
			return false
		}
		return this.client.queuePoint({ ...point, actor: this.currentActor })
	}

	/**
	 * Queues a full snapshot of the visitor's traits, see `PrismClient.traits`.
	 *
	 * @return true when the snapshot was queued
	 */
	traits(snapshot: Record<string, PropertyValue>): boolean {
		if (this.currentActor === null) {
			return false
		}
		return this.client.traits(this.currentActor, snapshot)
	}

	/**
	 * Stops tracking this visitor: stores the opt-out in every tab of the page, removes the identifier,
	 * cancels requests in flight and drops queued points. Other tabs of the same origin follow through
	 * the storage event.
	 */
	async optOut(): Promise<void> {
		if (this.stopped) {
			return
		}
		await this.withIdentityLock(() => {
			this.environment.storage.setItem(this.consentKey, OPTED_OUT)
			this.environment.storage.removeItem(this.identityKey)
		})
		this.setActor(null)
	}

	/**
	 * Starts tracking again with a new identifier. Any earlier identifier is replaced, so the new
	 * visitor cannot be linked to the one that opted out.
	 */
	async optIn(): Promise<void> {
		if (this.stopped) {
			return
		}
		const actor = await this.withIdentityLock(() => {
			this.environment.storage.setItem(this.consentKey, OPTED_IN)
			return this.readActor(true)
		})
		this.setActor(actor)
	}

	/**
	 * Stops heartbeats and listeners, sends what is queued and releases the locks. Calling it again does
	 * nothing.
	 */
	async stop(): Promise<void> {
		if (this.stopped) {
			return
		}
		this.stopped = true
		this.cancelIdleTimer()
		this.releaseHeartbeat()
		for (const detach of this.detachers.splice(0)) {
			detach()
		}
		this.currentActor = null
		await this.client.close()
	}

	/**
	 * Reads the stored consent and identifier and follows them.
	 *
	 * @throws Error when the storage is blocked or the stored identifier is not valid
	 */
	async start(): Promise<void> {
		this.listen(this.environment.window, "pagehide", this.handlePageHide)
		this.listen(this.environment.window, "pageshow", this.handlePageShow)
		this.listen(this.environment.window, "storage", this.handleStorage)
		this.listen(this.environment.document, "visibilitychange", this.handleVisibilityChange)
		for (const type of INTERACTION_EVENTS) {
			this.listen(this.environment.window, type, this.handleInteraction, { capture: true, passive: true })
		}
		const actor = await this.withIdentityLock(() => this.readActor(false))
		this.setActor(actor)
	}

	private listen(
		target: EventTarget,
		type: string,
		listener: (event: Event) => void,
		options?: AddEventListenerOptions,
	): void {
		target.addEventListener(type, listener, options)
		this.detachers.push(() => target.removeEventListener(type, listener, options))
	}

	private withIdentityLock<T>(work: () => T): Promise<T> {
		return this.environment.locks.request(this.identityLock, () => work()) as Promise<T>
	}

	/**
	 * Reads the consent and the identifier under the identity lock, so tabs opening together share one
	 * identifier. A stored identifier that is not valid throws: replacing it would silently split the
	 * visitor's history.
	 *
	 * @param replaceIdentifier true to make a new identifier even when one is stored
	 * @return the visitor, or `null` when the visitor has opted out
	 */
	private readActor(replaceIdentifier: boolean): Actor | null {
		const { storage } = this.environment
		if (storage.getItem(this.consentKey) === OPTED_OUT) {
			return null
		}
		const stored = storage.getItem(this.identityKey)
		if (!replaceIdentifier && stored !== null) {
			return new Actor(ACTOR_KIND, stored)
		}
		const identifier = this.environment.createId()
		storage.setItem(this.identityKey, identifier)
		return new Actor(ACTOR_KIND, identifier)
	}

	/**
	 * Follows a new visitor state from storage. A visitor who just became active is due a heartbeat
	 * owner; an opt-out drops everything the visitor still had queued.
	 */
	private setActor(next: Actor | null): void {
		if (this.stopped) {
			return
		}
		const previous = this.currentActor
		this.currentActor = next
		if (next === null) {
			this.cancelIdleTimer()
			this.releaseHeartbeat()
			this.idle = false
			this.client.discardQueued()
			return
		}
		if (previous === null) {
			this.idle = false
			this.armIdleTimer()
		}
		this.requestHeartbeatOwnership()
	}

	/** Re-reads the consent and identifier after another tab or a page restore changed them. */
	private refresh(): void {
		this.withIdentityLock(() => this.readActor(false)).then(
			(actor) => {
				if (!this.stopped) {
					this.setActor(actor)
				}
			},
			(error: unknown) => {
				console.warn("prism: could not read the visitor identifier, tracking stopped", error)
				if (!this.stopped) {
					this.setActor(null)
				}
			},
		)
	}

	/**
	 * Asks for the heartbeat lock. Only one tab holds it, so several visible tabs send one heartbeat
	 * stream. The lock is kept until the tab is hidden, idle or stopped.
	 */
	private requestHeartbeatOwnership(): void {
		if (
			this.stopped ||
			this.currentActor === null ||
			this.idle ||
			this.heartbeatOwner !== undefined ||
			this.environment.document.visibilityState !== "visible"
		) {
			return
		}
		const owner = new AbortController()
		this.heartbeatOwner = owner
		this.environment.locks
			.request(this.heartbeatLock, { signal: owner.signal }, () => this.holdHeartbeat(owner.signal))
			.catch((error: unknown) => {
				if (!owner.signal.aborted) {
					console.warn("prism: could not take the heartbeat lock", error)
				}
			})
	}

	/**
	 * Sends a heartbeat now and then every `heartbeatMs`, until `signal` fires. The returned promise
	 * settles only then, which is what releases the lock.
	 */
	private holdHeartbeat(signal: AbortSignal): Promise<void> {
		return new Promise((resolve) => {
			if (signal.aborted) {
				resolve()
				return
			}
			signal.addEventListener(
				"abort",
				() => {
					this.cancelHeartbeat?.()
					this.cancelHeartbeat = undefined
					resolve()
				},
				{ once: true },
			)
			const beat = (): void => {
				if (this.currentActor !== null) {
					this.client.queuePoint({ name: "web.heartbeat", actor: this.currentActor })
				}
				this.cancelHeartbeat = this.environment.setTimer(beat, this.heartbeatMs)
			}
			beat()
		})
	}

	private releaseHeartbeat(): void {
		this.heartbeatOwner?.abort()
		this.heartbeatOwner = undefined
	}

	/** Starts the idle countdown again; it runs out only after `idleMs` without a trusted interaction. */
	private armIdleTimer(): void {
		this.cancelIdleTimer()
		this.cancelIdle = this.environment.setTimer(() => {
			this.cancelIdle = undefined
			this.idle = true
			this.releaseHeartbeat()
		}, this.idleMs)
	}

	private cancelIdleTimer(): void {
		this.cancelIdle?.()
		this.cancelIdle = undefined
	}

	private readonly handleInteraction = (event: Event): void => {
		if (!event.isTrusted || this.stopped || this.currentActor === null) {
			return
		}
		const resuming = this.idle
		this.idle = false
		this.armIdleTimer()
		if (resuming) {
			this.client.queuePoint({ name: "web.interaction", actor: this.currentActor })
			this.requestHeartbeatOwnership()
		}
	}

	private readonly handleVisibilityChange = (): void => {
		if (this.environment.document.visibilityState === "visible") {
			this.requestHeartbeatOwnership()
		} else {
			this.releaseHeartbeat()
		}
	}

	/**
	 * Gives the heartbeat up when the page is hidden or leaves the page cache. The client flushes the
	 * queue itself on the same event, with keepalive, so nothing is sent from here.
	 */
	private readonly handlePageHide = (): void => {
		this.releaseHeartbeat()
	}

	/**
	 * Runs on every page show, including a restore from the page cache, where the storage may have
	 * changed while the page was frozen.
	 */
	private readonly handlePageShow = (): void => {
		this.refresh()
	}

	private readonly handleStorage = (event: Event): void => {
		const { key } = event as StorageEvent
		if (key === null || key === this.identityKey || key === this.consentKey) {
			this.refresh()
		}
	}
}

/**
 * Makes a path safe to store: only the path, never the query string or the fragment.
 *
 * @throws TypeError when the path does not start with `/`
 * @throws RangeError when the path is longer than the property limit
 */
function visiblePath(path: string): string {
	if (typeof path !== "string" || !path.startsWith("/")) {
		throw new TypeError("path must start with /")
	}
	const cut = path.search(/[?#]/)
	const pathOnly = cut === -1 ? path : path.slice(0, cut)
	if (pathOnly.length > MAX_PATH_LENGTH) {
		throw new RangeError(`path must be at most ${MAX_PATH_LENGTH} characters without the query string`)
	}
	return pathOnly
}

/**
 * @throws TypeError when the source is not a string
 * @throws RangeError when the source is blank, longer than 128 characters or has control characters
 */
function printableUtmSource(source: string): string {
	if (typeof source !== "string") {
		throw new TypeError("utmSource must be a string")
	}
	if (source.trim() === "" || source.length > MAX_UTM_SOURCE_LENGTH || /\p{Cc}/u.test(source)) {
		throw new RangeError(`utmSource must be printable text of 1 to ${MAX_UTM_SOURCE_LENGTH} characters`)
	}
	return source
}

function assertPositive(name: string, value: number): number {
	if (!Number.isFinite(value) || value <= 0) {
		throw new RangeError(`${name} must be a positive number`)
	}
	return value
}

/**
 * Looks up the page's storage, locks and random ids and fails when one is missing or blocked, so the
 * tracker never starts without a way to keep the visitor's identifier.
 *
 * @throws Error when the page is not a browser or a browser API is missing or blocked
 */
function currentBrowserEnvironment(): BrowserEnvironment {
	if (typeof window === "undefined" || typeof document === "undefined" || typeof navigator === "undefined") {
		throw new Error("startBrowser needs a browser page: window, document and navigator are not available")
	}
	let storage: Storage
	try {
		storage = window.localStorage
	} catch (cause) {
		throw new Error("localStorage is blocked, so the visitor cannot be tracked", { cause })
	}
	if (!navigator.locks) {
		throw new Error("Web Locks are not available, so the visitor cannot be tracked")
	}
	if (typeof crypto === "undefined" || typeof crypto.randomUUID !== "function") {
		throw new Error("crypto.randomUUID is not available (it needs a secure page), so the visitor cannot be tracked")
	}
	return {
		storage,
		locks: navigator.locks,
		document,
		window,
		setTimer: (callback, delayMs) => {
			const handle = window.setTimeout(callback, delayMs)
			return () => window.clearTimeout(handle)
		},
		createId: () => crypto.randomUUID(),
	}
}
