import { afterEach, beforeEach, describe, expect, test } from "bun:test"
import * as prism from "../src/index.ts"
import { type BrowserEnvironment, type BrowserTrackerOptions, BrowserTracker, openBrowserTracker } from "../src/browser.ts"
import { PrismClient, type PrismError } from "../src/index.ts"

const BASE_URL = "https://prism.test/api"
const NAMESPACE = "shop"
const IDENTITY_KEY = `prism:${NAMESPACE}:identity`
const CONSENT_KEY = `prism:${NAMESPACE}:consent`

interface SentRequest {
	/** The project key from the Authorization header, which names the tab that sent it. */
	key: string
	body: any
	keepalive: boolean | undefined
	signal: AbortSignal
}

let originalFetch: typeof fetch
let sent: SentRequest[] = []
let answer: (request: SentRequest) => Response | Promise<Response> = acceptAll
let errors: PrismError[] = []

function acceptAll(request: SentRequest): Response {
	return Response.json({
		accepted: request.body.events.length,
		accepted_metrics: 0,
		overflowed_metrics: 0,
		rejected: [],
	})
}

function hangUntilAborted(request: SentRequest): Promise<Response> {
	return new Promise((_resolve, reject) => {
		request.signal.addEventListener("abort", () => reject(new DOMException("aborted", "AbortError")), { once: true })
	})
}

beforeEach(() => {
	originalFetch = globalThis.fetch
	globalThis.fetch = (async (_input: unknown, init?: RequestInit) => {
		const headers = init?.headers as Record<string, string>
		const request: SentRequest = {
			key: headers.Authorization!.replace("Bearer ", ""),
			body: JSON.parse(String(init?.body)),
			keepalive: init?.keepalive,
			signal: init!.signal!,
		}
		sent.push(request)
		return answer(request)
	}) as unknown as typeof fetch
})

afterEach(() => {
	globalThis.fetch = originalFetch
	sent = []
	answer = acceptAll
	errors = []
})

/** A `TrackedTarget` counts its live listeners, so a test can prove that stop removed them all. */
class TrackedTarget extends EventTarget {
	private readonly registrations = new Map<string, Set<EventListenerOrEventListenerObject>>()

	override addEventListener(
		type: string,
		listener: EventListenerOrEventListenerObject | null,
		options?: AddEventListenerOptions | boolean,
	): void {
		super.addEventListener(type, listener, options)
		if (listener === null) {
			return
		}
		const listeners = this.registrations.get(type) ?? new Set<EventListenerOrEventListenerObject>()
		listeners.add(listener)
		this.registrations.set(type, listeners)
	}

	override removeEventListener(
		type: string,
		listener: EventListenerOrEventListenerObject | null,
		options?: EventListenerOptions | boolean,
	): void {
		super.removeEventListener(type, listener, options)
		if (listener !== null) {
			this.registrations.get(type)?.delete(listener)
		}
	}

	/**
	 * Calls the listeners of `type` with an event that says whether a user caused it. Bun does not let a
	 * real event claim to be trusted, so user interactions are delivered this way.
	 */
	deliverUserEvent(type: string, trusted: boolean): void {
		const event = { type, isTrusted: trusted }
		for (const listener of this.registrations.get(type) ?? []) {
			if (typeof listener === "function") {
				listener(event as Event)
			}
		}
	}

	liveListeners(): number {
		let count = 0
		for (const listeners of this.registrations.values()) {
			count += listeners.size
		}
		return count
	}
}

class FakeDocument extends TrackedTarget {
	visibilityState: DocumentVisibilityState = "visible"

	show(state: DocumentVisibilityState): void {
		this.visibilityState = state
		this.dispatchEvent(new Event("visibilitychange"))
	}
}

/** Timers run only when the test advances time, in order of their due time. */
class FakeClock {
	private current = 0
	private timers: Array<{ due: number; run: () => void; cancelled: boolean }> = []

	readonly setTimer = (callback: () => void, delayMs: number): (() => void) => {
		const timer = { due: this.current + delayMs, run: callback, cancelled: false }
		this.timers.push(timer)
		return () => {
			timer.cancelled = true
		}
	}

	advance(milliseconds: number): void {
		const target = this.current + milliseconds
		for (;;) {
			this.timers = this.timers.filter((timer) => !timer.cancelled)
			const next = this.timers.filter((timer) => timer.due <= target).sort((a, b) => a.due - b.due)[0]
			if (next === undefined) {
				break
			}
			this.timers.splice(this.timers.indexOf(next), 1)
			this.current = next.due
			next.run()
		}
		this.current = target
	}

	pending(): number {
		return this.timers.filter((timer) => !timer.cancelled).length
	}
}

/** Web Locks with first-come grants per name; a request can be aborted while it waits. */
class FakeLocks {
	private readonly tails = new Map<string, Promise<void>>()

	request(name: string, first: unknown, second?: unknown): Promise<unknown> {
		const options = typeof first === "function" ? {} : (first as { signal?: AbortSignal })
		const callback = (typeof first === "function" ? first : second) as () => unknown
		const previous = this.tails.get(name) ?? Promise.resolve()
		let finish!: () => void
		const done = new Promise<void>((resolve) => {
			finish = resolve
		})
		this.tails.set(
			name,
			previous.then(() => done),
		)
		return new Promise((resolve, reject) => {
			const onAbort = () => reject(new DOMException("aborted", "AbortError"))
			options.signal?.addEventListener("abort", onAbort, { once: true })
			previous.then(async () => {
				options.signal?.removeEventListener("abort", onAbort)
				if (options.signal?.aborted) {
					finish()
					return
				}
				try {
					resolve(await callback())
				} catch (error) {
					reject(error)
				} finally {
					finish()
				}
			})
		})
	}
}

/** Storage shared by the tabs of one origin, which tells the other tabs about every change like a browser does. */
class SharedBrowser {
	readonly values = new Map<string, string>()
	readonly tabs: TrackedTarget[] = []
	readonly locks = new FakeLocks()
	readonly clock = new FakeClock()

	createTab(options: { blockedStorage?: boolean } = {}): Tab {
		const window = new TrackedTarget()
		const document = new FakeDocument()
		this.tabs.push(window)
		const storage = {
			getItem: (key: string): string | null => {
				this.guard(options)
				return this.values.get(key) ?? null
			},
			setItem: (key: string, value: string): void => {
				this.guard(options)
				this.values.set(key, value)
				this.announce(window, key)
			},
			removeItem: (key: string): void => {
				this.guard(options)
				this.values.delete(key)
				this.announce(window, key)
			},
		}
		const environment: BrowserEnvironment = {
			storage,
			locks: this.locks as unknown as LockManager,
			document,
			window,
			setTimer: this.clock.setTimer,
			createId: () => crypto.randomUUID(),
		}
		return { window, document, environment }
	}

	private guard(options: { blockedStorage?: boolean }): void {
		if (options.blockedStorage) {
			throw new DOMException("storage is blocked", "SecurityError")
		}
	}

	private announce(source: TrackedTarget, key: string): void {
		for (const tab of this.tabs) {
			if (tab !== source) {
				const event = new Event("storage")
				Object.defineProperty(event, "key", { value: key })
				tab.dispatchEvent(event)
			}
		}
	}
}

interface Tab {
	window: TrackedTarget
	document: FakeDocument
	environment: BrowserEnvironment
}

function optionsFor(key: string, extra: Partial<BrowserTrackerOptions> = {}): BrowserTrackerOptions {
	return {
		baseUrl: BASE_URL,
		apiKey: key,
		namespace: NAMESPACE,
		heartbeatMs: 1000,
		idleMs: 5000,
		flushInterval: 1,
		onError: (error) => errors.push(error),
		...extra,
	}
}

async function settle(): Promise<void> {
	await Bun.sleep(20)
}

/** Counts events of one name that one tab (by project key) has sent so far. */
function eventsSent(key: string, name: string): any[] {
	return sent
		.filter((request) => request.key === key)
		.flatMap((request) => request.body.events)
		.filter((event: any) => event.event_name === name)
}

describe("startBrowser without a browser", () => {
	test("importing the package does not touch the page and startBrowser refuses to run", async () => {
		expect(typeof prism.startBrowser).toBe("function")
		expect(typeof prism.PrismClient).toBe("function")
		await expect(prism.startBrowser(optionsFor("pk_test"))).rejects.toThrow("needs a browser page")
	})
})

describe("browser storage and identity", () => {
	test("blocked storage refuses to track and leaves no listeners behind", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab({ blockedStorage: true })
		await expect(openBrowserTracker(tab.environment, optionsFor("pk_a"))).rejects.toThrow("storage is blocked")
		expect(tab.window.liveListeners()).toBe(0)
		expect(tab.document.liveListeners()).toBe(0)
		expect(browser.clock.pending()).toBe(0)
	})

	test("racing tabs share one identifier and only one tab sends heartbeats", async () => {
		const browser = new SharedBrowser()
		const first = browser.createTab()
		const second = browser.createTab()
		const [tabA, tabB] = await Promise.all([
			openBrowserTracker(first.environment, optionsFor("pk_a")),
			openBrowserTracker(second.environment, optionsFor("pk_b")),
		])
		expect(tabA.actor).not.toBeNull()
		expect(tabB.actor?.id).toBe(tabA.actor?.id)
		expect(browser.values.get(IDENTITY_KEY)).toBe(tabA.actor?.id)

		browser.clock.advance(3000)
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat").length).toBeGreaterThanOrEqual(3)
		expect(eventsSent("pk_b", "web.heartbeat")).toHaveLength(0)

		first.document.show("hidden")
		second.document.show("visible")
		await settle()
		expect(eventsSent("pk_b", "web.heartbeat").length).toBeGreaterThanOrEqual(1)

		const beforeHandover = eventsSent("pk_a", "web.heartbeat").length
		browser.clock.advance(3000)
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat")).toHaveLength(beforeHandover)
		await tabA.stop()
		await tabB.stop()
	})

	test("an opt-out in one tab stops tracking in every other tab", async () => {
		const browser = new SharedBrowser()
		const first = browser.createTab()
		const second = browser.createTab()
		const tabA = await openBrowserTracker(first.environment, optionsFor("pk_a"))
		const tabB = await openBrowserTracker(second.environment, optionsFor("pk_b"))
		await tabB.optOut()
		await settle()
		expect(tabB.actor).toBeNull()
		expect(tabA.actor).toBeNull()
		expect(tabA.pageView("/home")).toBe(false)
		expect(browser.values.has(IDENTITY_KEY)).toBe(false)
		expect(browser.values.get(CONSENT_KEY)).toBe("out")
		await tabA.stop()
		await tabB.stop()
	})

	test("opt-in after opt-out generates a new identifier and keeps no old one", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		const firstId = tracker.actor!.id

		await tracker.optOut()
		expect(browser.values.has(IDENTITY_KEY)).toBe(false)
		expect(tracker.pageView("/after-optout")).toBe(false)

		await tracker.optIn()
		const secondId = tracker.actor!.id
		expect(secondId).not.toBe(firstId)
		expect(browser.values.get(IDENTITY_KEY)).toBe(secondId)
		expect([...browser.values.values()]).not.toContain(firstId)
		await tracker.stop()
	})

	test("a stored identifier that is not a valid actor id is replaced", async () => {
		const browser = new SharedBrowser()
		browser.values.set(IDENTITY_KEY, "   ")
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		expect(tracker.actor!.id).not.toBe("   ")
		expect(browser.values.get(IDENTITY_KEY)).toBe(tracker.actor!.id)
		await tracker.stop()
	})
})

describe("browser lifecycle", () => {
	test("idle pauses heartbeats until a trusted interaction resumes them", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		await settle()
		browser.clock.advance(5000)
		await settle()
		const whenIdle = eventsSent("pk_a", "web.heartbeat").length

		browser.clock.advance(10_000)
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat")).toHaveLength(whenIdle)

		tab.window.deliverUserEvent("keydown", false)
		browser.clock.advance(2000)
		await settle()
		expect(eventsSent("pk_a", "web.interaction")).toHaveLength(0)
		expect(eventsSent("pk_a", "web.heartbeat")).toHaveLength(whenIdle)

		tab.window.deliverUserEvent("keydown", true)
		await settle()
		expect(eventsSent("pk_a", "web.interaction")).toHaveLength(1)
		browser.clock.advance(2000)
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat").length).toBeGreaterThan(whenIdle)
		await tracker.stop()
	})

	test("a hidden tab releases the heartbeat and a restored page resumes it without duplicate listeners", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		const listenersAfterStart = tab.window.liveListeners()
		expect(listenersAfterStart).toBe(7)

		await settle()
		tab.window.dispatchEvent(new Event("pagehide"))
		await settle()
		const beforeFrozen = eventsSent("pk_a", "web.heartbeat").length
		browser.clock.advance(4000)
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat")).toHaveLength(beforeFrozen)

		tab.window.dispatchEvent(new Event("pageshow"))
		await settle()
		expect(tab.window.liveListeners()).toBe(listenersAfterStart)
		browser.clock.advance(1000)
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat").length).toBeGreaterThan(beforeFrozen)
		expect(tracker.actor).not.toBeNull()
		await tracker.stop()
	})

	test("visibility changes hand the heartbeat over to a visible tab", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		await settle()
		tab.document.show("hidden")
		await settle()
		const hiddenAt = eventsSent("pk_a", "web.heartbeat").length
		browser.clock.advance(3000)
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat")).toHaveLength(hiddenAt)

		tab.document.show("visible")
		await settle()
		expect(eventsSent("pk_a", "web.heartbeat").length).toBeGreaterThan(hiddenAt)
		await tracker.stop()
	})

	test("repeated start and stop leave no listeners, timers or heartbeats behind", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		for (let round = 0; round < 3; round++) {
			const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
			expect(tab.window.liveListeners()).toBe(7)
			await tracker.stop()
			await tracker.stop()
			expect(tab.window.liveListeners()).toBe(0)
			expect(tab.document.liveListeners()).toBe(0)
			expect(browser.clock.pending()).toBe(0)
			expect(tracker.actor).toBeNull()
			expect(tracker.pageView("/after-stop")).toBe(false)

			const before = sent.length
			browser.clock.advance(20_000)
			await settle()
			expect(sent.length).toBe(before)
		}
	})

	test("opting out while a request is in flight cancels it and sends nothing more", async () => {
		answer = hangUntilAborted
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		tracker.pageView("/checkout")
		await settle()
		const requestsInFlight = sent.length
		expect(requestsInFlight).toBeGreaterThan(0)

		await tracker.optOut()
		expect(sent.every((request) => request.signal.aborted)).toBe(true)
		expect(tracker.actor).toBeNull()
		expect(browser.values.get(CONSENT_KEY)).toBe("out")

		browser.clock.advance(20_000)
		await settle()
		expect(sent).toHaveLength(requestsInFlight)
		expect(errors).toHaveLength(0)
		await tracker.stop()
	})

	test("opting out drops points that were still queued", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a", { flushInterval: 60_000 }))
		expect(tracker.pageView("/cart")).toBe(true)
		await tracker.optOut()
		await tracker.stop()
		expect(sent).toHaveLength(0)
		expect(errors).toHaveLength(0)
	})
})

describe("page and identity data", () => {
	test("a page view carries only the visible path and the permitted campaign source", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		const visitorId = tracker.actor!.id
		expect(tracker.pageView("/shop/item?token=secret#top", { utmSource: "newsletter" })).toBe(true)
		await tracker.stop()

		const [pageView] = eventsSent("pk_a", "page_view")
		expect(pageView.properties).toEqual({ path: "/shop/item", utm_source: "newsletter" })
		expect(pageView.actor_kind).toBe("web")
		expect(pageView.actor_id).toBe(visitorId)
		expect(JSON.stringify(sent)).not.toContain("token=secret")
	})

	test("invalid paths and campaign sources are refused at the call", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		expect(() => tracker.pageView("shop")).toThrow(TypeError)
		expect(() => tracker.pageView("/shop", { utmSource: "bad\u0007source" })).toThrow(RangeError)
		expect(() => tracker.pageView("/shop", { utmSource: "x".repeat(129) })).toThrow(RangeError)
		await tracker.stop()
	})

	test("track and traits add the visitor and nothing else", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		const visitorId = tracker.actor!.id
		expect(tracker.track({ name: "signup", value: 1, properties: { plan: "pro" } })).toBe(true)
		expect(tracker.traits({ plan: "pro" })).toBe(true)
		await tracker.stop()

		const [signup] = eventsSent("pk_a", "signup")
		expect(signup.actor_id).toBe(visitorId)
		const [traits] = eventsSent("pk_a", "prism.actor_traits")
		expect(traits.actor_kind).toBe("web")
		expect(traits.properties.trait_revision).toMatch(/^[0-9a-f-]{36}$/)
	})

	test("the actor is frozen and of the web kind", async () => {
		const browser = new SharedBrowser()
		const tab = browser.createTab()
		const tracker = await openBrowserTracker(tab.environment, optionsFor("pk_a"))
		expect(Object.isFrozen(tracker.actor)).toBe(true)
		expect(tracker.actor!.kind).toBe("web")
		expect(tracker).toBeInstanceOf(BrowserTracker)
		await tracker.stop()
	})
})

describe("keepalive", () => {
	test("keepalive is decided by encoded bytes, not by characters", async () => {
		const client = new PrismClient(BASE_URL, "pk_k", { flushInterval: 60_000, onError: (error) => errors.push(error) })
		const largeText = "语".repeat(1000)
		const properties: Record<string, string> = {}
		for (let index = 0; index < 30; index++) {
			properties[`p${index}`] = largeText
		}
		client.queuePoint({ name: "large", properties })
		globalThis.dispatchEvent(new Event("pagehide"))
		await settle()
		expect(eventsSent("pk_k", "large")).toHaveLength(1)
		expect(sent[0]!.keepalive).toBe(false)

		sent = []
		client.queuePoint({ name: "small" })
		await client.flush()
		expect(sent[0]!.keepalive).toBe(true)
		await client.close()
	})
})
