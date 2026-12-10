import puppeteer from "puppeteer-core"
import { ADMIN, API_URL, BASE_URL, CHROMIUM, HEAVY_DATA_PANELS } from "./config.mjs"
import { instrumentation } from "./instrument.mjs"

export const sleep = (milliseconds) => new Promise((resolve) => setTimeout(resolve, milliseconds))

/**
 * Launches Chromium. `gpu: "software"` is the headless default (SwiftShader/software compositing);
 * `gpu: "hardware"` runs headed on the real GPU through ANGLE (needs a display).
 */
export async function launchBrowser({ gpu = "software" } = {}) {
	const args = [
		"--no-sandbox",
		"--ignore-certificate-errors",
		"--enable-precise-memory-info",
		"--js-flags=--expose-gc",
		"--disable-background-timer-throttling",
		"--disable-renderer-backgrounding",
		"--disable-backgrounding-occluded-windows",
		"--no-first-run",
		"--disable-features=Translate,MediaRouter",
	]
	if (gpu === "hardware") {
		args.push("--enable-gpu-rasterization", "--ignore-gpu-blocklist", "--enable-zero-copy", "--use-gl=angle", "--use-angle=gl", "--enable-features=Vulkan,CanvasOopRasterization")
	}
	return puppeteer.launch({
		executablePath: CHROMIUM,
		headless: gpu !== "hardware",
		args,
		defaultViewport: null,
		protocolTimeout: 600000,
	})
}

/** Signs in through the API and returns the session cookies for the origin. */
export async function sessionCookies() {
	const jar = new Map()
	const request = async (method, path, body) => {
		const headers = { "content-type": "application/json" }
		if (jar.has("XSRF-TOKEN")) {
			headers["x-xsrf-token"] = jar.get("XSRF-TOKEN")
		}
		headers.cookie = [...jar].map(([name, value]) => `${name}=${value}`).join("; ")
		const response = await fetch(API_URL + path, { method, headers, body: body && JSON.stringify(body) })
		for (const cookie of response.headers.getSetCookie()) {
			const [pair] = cookie.split(";")
			const index = pair.indexOf("=")
			jar.set(pair.slice(0, index), pair.slice(index + 1))
		}
		return response
	}
	await request("GET", "/api/v1/setup/status")
	const login = await request("POST", "/api/v1/auth/login", { email: ADMIN.email, password: ADMIN.password })
	if (!login.ok) {
		throw new Error(`login failed ${login.status}`)
	}
	return [...jar].map(([name, value]) => ({ name, value, url: BASE_URL }))
}

/** Records every network request of a page through CDP: timing, sizes, headers, initiators. */
export class NetworkRecorder {
	constructor(cdp) {
		this.requests = new Map()
		this.inflight = 0
		this.lastEvent = 0
		cdp.on("Network.requestWillBeSent", (event) => {
			this.lastEvent = Date.now()
			if (event.redirectResponse && this.requests.has(event.requestId)) {
				this.requests.get(event.requestId).redirected = true
				this.inflight--
			}
			const key = event.redirectResponse ? `${event.requestId}#r` : event.requestId
			this.requests.set(key, {
				id: key,
				url: event.request.url,
				method: event.request.method,
				postData: event.request.postData,
				type: event.type,
				start: event.timestamp,
				initiatorType: event.initiator.type,
				initiatorUrl: event.initiator.url ?? event.initiator.stack?.callFrames?.[0]?.url,
				decoded: 0,
				encoded: 0,
			})
			this.inflight++
		})
		cdp.on("Network.responseReceived", (event) => {
			const request = this.requests.get(event.requestId)
			if (request) {
				const response = event.response
				request.status = response.status
				request.mime = response.mimeType
				request.protocol = response.protocol
				request.fromCache = response.fromDiskCache || response.fromPrefetchCache
				request.headers = Object.fromEntries(Object.entries(response.headers).map(([name, value]) => [name.toLowerCase(), value]))
				request.responseStart = event.timestamp
				request.timing = response.timing
			}
		})
		cdp.on("Network.dataReceived", (event) => {
			const request = this.requests.get(event.requestId)
			if (request) {
				request.decoded += event.dataLength
			}
		})
		cdp.on("Network.requestServedFromCache", (event) => {
			const request = this.requests.get(event.requestId)
			if (request) {
				request.fromCache = true
			}
		})
		cdp.on("Network.loadingFinished", (event) => {
			this.lastEvent = Date.now()
			const request = this.requests.get(event.requestId)
			if (request && request.end === undefined) {
				request.end = event.timestamp
				request.encoded = event.encodedDataLength
				this.inflight--
			}
		})
		cdp.on("Network.loadingFailed", (event) => {
			this.lastEvent = Date.now()
			const request = this.requests.get(event.requestId)
			if (request && request.end === undefined) {
				request.end = event.timestamp
				request.failed = event.errorText
				this.inflight--
			}
		})
	}
}

/**
 * One measured tab: fresh CDP session with throttling applied, instrumentation injected, network recorded.
 */
export class Tab {
	static async open(context, profile, { react = false, cookies = true, cookieJar } = {}) {
		const page = await context.newPage()
		const cdp = await page.createCDPSession()
		const tab = new Tab(page, cdp, profile)
		await cdp.send("Network.enable", { maxPostDataSize: 4096 })
		await cdp.send("Performance.enable", { timeDomain: "timeTicks" })
		await cdp.send("Page.enable")
		await page.setViewport({ width: profile.width, height: profile.height, deviceScaleFactor: profile.deviceScaleFactor, isMobile: profile.mobile, hasTouch: profile.mobile })
		if (profile.mobile) {
			await page.setUserAgent("Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.0.0 Mobile Safari/537.36")
		}
		if (profile.cpu > 1) {
			await cdp.send("Emulation.setCPUThrottlingRate", { rate: profile.cpu })
		}
		if (profile.network) {
			await cdp.send("Network.emulateNetworkConditions", { offline: false, ...profile.network })
		}
		if (cookies && cookieJar) {
			await cdp.send("Network.setCookies", { cookies: cookieJar })
		}
		await page.evaluateOnNewDocument(instrumentation({ react }))
		tab.recorder = new NetworkRecorder(cdp)
		return tab
	}

	constructor(page, cdp, profile) {
		this.page = page
		this.cdp = cdp
		this.profile = profile
	}

	async goto(url, { waitFor = "load" } = {}) {
		await this.page.goto(BASE_URL + url, { waitUntil: waitFor, timeout: 300000 })
	}

	/** Chrome's own counters: heap, DOM nodes, listeners, and the main thread time split. */
	async metrics() {
		const { metrics } = await this.cdp.send("Performance.getMetrics")
		return Object.fromEntries(metrics.map((metric) => [metric.name, metric.value]))
	}

	async gcMetrics() {
		await this.cdp.send("HeapProfiler.collectGarbage")
		await this.cdp.send("HeapProfiler.collectGarbage")
		return this.metrics()
	}

	/** Resolves once the page has been quiet (no requests in flight, no DOM or canvas change) for `quietMs`. */
	async settle({ quietMs = 600, timeoutMs = 240000, expectFooters = 0 } = {}) {
		const deadline = Date.now() + timeoutMs
		for (;;) {
			const state = await this.page.evaluate(
				(expected) => ({
					now: performance.now(),
					lastActivity: window.__bench.lastActivity,
					footers: expected ? document.querySelectorAll("div.tabular-nums").length : 0,
				}),
				expectFooters
			)
			const idle = this.recorder.inflight <= 0 && Date.now() - this.recorder.lastEvent > quietMs && state.now - state.lastActivity > quietMs
			if (idle && (!expectFooters || state.footers >= expectFooters)) {
				return state
			}
			if (Date.now() > deadline) {
				throw new Error(`settle timeout: inflight=${this.recorder.inflight} footers=${state.footers}`)
			}
			await sleep(150)
		}
	}

	async close() {
		await this.page.close().catch(() => {})
	}
}

export const dashboardFooters = HEAVY_DATA_PANELS
