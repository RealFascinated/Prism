import { PrismClient } from "prism-analytics-client"

const baseUrl = process.env.PRISM_URL
const apiKey = process.env.PRISM_API_KEY
if (baseUrl === undefined || apiKey === undefined) {
	console.error("Set PRISM_URL (for example https://prism.example.com/api) and PRISM_API_KEY.")
	process.exit(1)
}

const client = new PrismClient(baseUrl, apiKey, {
	metricsFlushIntervalMs: 5000,
	onError: (error) => console.warn(`Prism: ${error.message}`),
})

const requests = client.counter("http.requests", { route: "/users" })
const queueDepth = client.gauge("queue.depth")
const latency = client.histogram("http.latency_ms", { route: "/users" })

let stopping = false
process.on("SIGINT", () => {
	stopping = true
})

console.log("Recording metrics. Press Ctrl+C to stop.")
while (!stopping) {
	requests.add()
	queueDepth.set(Math.round(Math.random() * 50))
	await latency.time(() => new Promise((resolve) => setTimeout(resolve, 5 + Math.random() * 45)))
	await new Promise((resolve) => setTimeout(resolve, 100))
}

await client.close()
