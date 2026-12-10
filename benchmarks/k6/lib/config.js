/** Environment-driven settings shared by every scenario. The runner passes them as `BENCH_*` variables. */

const seed = JSON.parse(open(__ENV.BENCH_SEED_FILE));

export const apiUrl = __ENV.BENCH_API_URL || seed.apiUrl;
export const smoke = __ENV.BENCH_SMOKE === "1";
export const admin = seed.admin;
export const orgId = seed.orgId;
export const projects = seed.projects;

/**
 * Reads a scenario parameter: the environment variable wins, then the smoke default when smoke mode is on, then the
 * normal default. Numeric defaults give a number back.
 */
export function param(name, defaultValue, smokeValue = defaultValue) {
	const raw = __ENV[name];
	if (raw !== undefined && raw !== "") {
		return typeof defaultValue === "number" ? Number(raw) : raw;
	}
	return smoke ? smokeValue : defaultValue;
}

export const projectSize = param("BENCH_SIZE", "small");

/** The seeded project the scenario runs against. */
export function project(size = projectSize) {
	const seeded = projects[size];
	if (!seeded) {
		throw new Error(`unknown project size ${size}`);
	}
	return seeded;
}
