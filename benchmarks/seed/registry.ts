import { ApiClient } from "./api-client.ts";
import { REGISTRY_TIMEOUT_MS } from "./config.ts";

const REGISTRY_PATHS = ["event-names", "properties"];
const POLL_INTERVAL_MS = 10_000;

/**
 * The registry is filled by a scheduled backend task, so poll until a project lists event names and properties.
 *
 * @throws when a list is still empty after the timeout
 */
export async function waitForRegistry(client: ApiClient, label: string, projectId: string): Promise<void> {
	const deadline = Date.now() + REGISTRY_TIMEOUT_MS;
	for (const path of REGISTRY_PATHS) {
		while (true) {
			const items = await client.json<unknown[]>("GET", `/api/v1/projects/${projectId}/${path}?limit=1000`);
			if (items.length > 0) {
				console.log(`registry ${label} ${path}: ${items.length}`);
				break;
			}
			if (Date.now() > deadline) {
				throw new Error(`registry ${path} of ${label} still empty after ${REGISTRY_TIMEOUT_MS / 60_000} minutes`);
			}
			await new Promise((resolve) => setTimeout(resolve, POLL_INTERVAL_MS));
		}
	}
}
