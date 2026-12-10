import { PrismClient } from "prism-analytics-client"
import { backfill } from "./backfill.ts"
import { type Config, loadConfig } from "./config.ts"
import { ServerSimulation } from "./simulation.ts"

let config: Config
try {
	config = loadConfig(process.env)
} catch (error) {
	console.error(error instanceof Error ? error.message : error)
	process.exit(1)
}

const client = new PrismClient(config.baseUrl, config.apiKey, {
	defaultProperties: { game_version: "1.21.4" },
	onError: (error) => console.warn(`Prism: ${error.message}`),
})
const simulations = config.serverNames.map((serverName) => new ServerSimulation(serverName))

let stopping = false
let wakeUp: () => void = () => {}
const stop = () => {
	stopping = true
	wakeUp()
}
process.on("SIGINT", stop)
process.on("SIGTERM", stop)

if (config.backfillHours > 0) {
	await backfill(config, simulations)
}

console.log(
	`Sending telemetry for ${config.serverNames.join(", ")} every ${config.intervalSeconds}s. Press Ctrl+C to stop.`
)
const intervalMilliseconds = config.intervalSeconds * 1000
while (!stopping) {
	const now = new Date()
	for (const simulation of simulations) {
		for (const { name, value, properties, actorId } of simulation.step(now)) {
			client.queuePoint({ name, value, properties, actorId })
		}
	}
	await new Promise<void>((resolve) => {
		wakeUp = resolve
		setTimeout(resolve, intervalMilliseconds)
	})
}

await client.close()
console.log("Stopped.")
