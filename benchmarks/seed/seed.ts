import { ApiClient } from "./api-client.ts";
import { parseArguments } from "./arguments.ts";
import { clickhouse } from "./clickhouse.ts";
import { PROJECT_SIZES } from "./config.ts";
import { countRows, loadEvents, resetProject } from "./event-loader.ts";
import { provision, signIn } from "./provisioner.ts";
import { waitForRegistry } from "./registry.ts";

const { rows, reset } = parseArguments(process.argv.slice(2));
const client = new ApiClient();
await signIn(client);
const seed = await provision(client);
console.log("provisioned org and 3 projects, keys in the seed file");

for (const size of PROJECT_SIZES) {
	const project = seed.projects[size];
	if (reset) {
		await resetProject(project.id);
	}
	console.log(`loading ${rows[size]} rows into ${project.slug}`);
	const seconds = await loadEvents(project.id, project.retentionDays, rows[size]);
	const counts = await countRows(project.id);
	console.log(`${size}: events=${counts.events} rollup=${counts.rollup} load=${seconds.toFixed(1)}s`);
	if (counts.events !== counts.rollup) {
		throw new Error(`rollup of ${size} does not match the raw rows`);
	}
}
for (const size of PROJECT_SIZES) {
	await waitForRegistry(client, size, seed.projects[size].id);
}
await clickhouse.close();
