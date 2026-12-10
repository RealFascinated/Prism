export interface Config {
	baseUrl: string
	apiKey: string
	serverNames: string[]
	intervalSeconds: number
	backfillHours: number
}

const MAX_BACKFILL_HOURS = 168

function parseNumber(
	name: string,
	raw: string | undefined,
	fallback: number,
	minimum: number,
	maximum: number
): number {
	if (raw === undefined || raw === "") {
		return fallback
	}
	const value = Number(raw)
	if (!Number.isFinite(value) || value < minimum || value > maximum) {
		throw new Error(`${name} must be a number between ${minimum} and ${maximum}`)
	}
	return value
}

/** Reads the configuration from environment variables; the URL and API key have no defaults. */
export function loadConfig(env: Record<string, string | undefined>): Config {
	const missing = ["PRISM_URL", "PRISM_API_KEY"].filter((name) => !env[name])
	if (missing.length > 0) {
		throw new Error(`Missing required environment variables: ${missing.join(", ")}`)
	}
	const serverNames = (env.SERVER_NAMES || "survival,creative")
		.split(",")
		.map((name) => name.trim())
		.filter((name) => name !== "")
	if (serverNames.length === 0) {
		throw new Error("SERVER_NAMES must list at least one server")
	}
	return {
		baseUrl: `${(env.PRISM_URL as string).replace(/\/+$/, "")}/api`,
		apiKey: env.PRISM_API_KEY as string,
		serverNames,
		intervalSeconds: parseNumber("INTERVAL_SECONDS", env.INTERVAL_SECONDS, 10, 1, 3600),
		backfillHours: parseNumber("BACKFILL_HOURS", env.BACKFILL_HOURS, 0, 0, MAX_BACKFILL_HOURS),
	}
}
