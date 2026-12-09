import dashboard from "../dashboard.json"

const COOKIE_CSRF = "XSRF-TOKEN"

function requireEnv(names: string[]): Record<string, string> {
	const missing = names.filter((name) => !process.env[name])
	if (missing.length > 0) {
		console.error(`Missing required environment variables: ${missing.join(", ")}`)
		process.exit(1)
	}
	return Object.fromEntries(names.map((name) => [name, process.env[name] as string]))
}

const env = requireEnv(["PRISM_URL", "PRISM_EMAIL", "PRISM_PASSWORD", "PRISM_PROJECT_ID"])
const baseUrl = env.PRISM_URL.replace(/\/+$/, "")
const cookies = new Map<string, string>()

function storeCookies(response: Response): void {
	for (const header of response.headers.getSetCookie()) {
		const [pair] = header.split(";")
		const separator = pair.indexOf("=")
		cookies.set(pair.slice(0, separator).trim(), pair.slice(separator + 1))
	}
}

async function request(method: string, path: string, body?: unknown): Promise<Response> {
	const headers: Record<string, string> = {
		Cookie: [...cookies].map(([name, value]) => `${name}=${value}`).join("; "),
	}
	const csrfToken = cookies.get(COOKIE_CSRF)
	if (csrfToken) {
		headers["X-XSRF-TOKEN"] = decodeURIComponent(csrfToken)
	}
	if (body !== undefined) {
		headers["Content-Type"] = "application/json"
	}
	const response = await fetch(`${baseUrl}${path}`, {
		method,
		headers,
		body: body === undefined ? undefined : JSON.stringify(body),
	})
	storeCookies(response)
	return response
}

async function expectOk(response: Response, action: string): Promise<Response> {
	if (!response.ok) {
		console.error(`${action} failed with HTTP ${response.status}: ${await response.text()}`)
		process.exit(1)
	}
	return response
}

await request("GET", "/api/v1/auth/me")
await expectOk(
	await request("POST", "/api/v1/auth/login", {
		email: env.PRISM_EMAIL,
		password: env.PRISM_PASSWORD,
	}),
	"Sign-in"
)
const created = await expectOk(
	await request("POST", `/api/v1/projects/${env.PRISM_PROJECT_ID}/dashboards`, dashboard),
	"Creating the dashboard"
)
const { id } = (await created.json()) as { id: string }
console.log(`Created dashboard ${id}`)
