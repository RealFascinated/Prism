import { API_URL } from "./config.ts";

/** Session client: keeps cookies and echoes the XSRF cookie as the header, the way the web app does. */
export class ApiClient {
	private readonly cookies = new Map<string, string>();

	async request(method: string, path: string, body?: unknown): Promise<Response> {
		const headers: Record<string, string> = { Accept: "application/json" };
		if (body !== undefined) {
			headers["Content-Type"] = "application/json";
		}
		const xsrfToken = this.cookies.get("XSRF-TOKEN");
		if (xsrfToken) {
			headers["X-XSRF-TOKEN"] = xsrfToken;
		}
		if (this.cookies.size > 0) {
			headers.Cookie = [...this.cookies].map(([name, value]) => `${name}=${value}`).join("; ");
		}
		const response = await fetch(`${API_URL}${path}`, {
			method,
			headers,
			body: body === undefined ? undefined : JSON.stringify(body),
		});
		this.storeCookies(response);
		return response;
	}

	async json<T>(method: string, path: string, body?: unknown): Promise<T> {
		const response = await this.request(method, path, body);
		if (!response.ok) {
			throw new Error(`${method} ${path} -> ${response.status}: ${(await response.text()).slice(0, 300)}`);
		}
		return (await response.json()) as T;
	}

	private storeCookies(response: Response): void {
		for (const setCookie of response.headers.getSetCookie()) {
			const [pair] = setCookie.split(";");
			const separator = pair.indexOf("=");
			const name = pair.slice(0, separator);
			const value = pair.slice(separator + 1);
			if (value === "") {
				this.cookies.delete(name);
			} else {
				this.cookies.set(name, value);
			}
		}
	}
}
