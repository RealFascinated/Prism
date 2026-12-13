import vocabulary from "./vocabulary.json";

export const BENCH_DIRECTORY = process.env.BENCH_DIR ?? "/mnt/data/liam/claude/temp/bench";
export const SEED_FILE = `${BENCH_DIRECTORY}/seed.json`;

export const API_URL = process.env.BENCH_API_URL ?? "http://127.0.0.1:18080";
export const CLICKHOUSE = {
	url: process.env.BENCH_CLICKHOUSE_URL ?? "http://127.0.0.1:28123",
	username: "prism",
	password: "prism",
	database: "prism",
};

export const ADMIN = { email: "bench-admin@prism.local", password: "bench-admin-password", displayName: "Bench Admin" };
export const ORG = { name: "Bench", slug: "bench" };
export const PUBLIC_KEY_ORIGIN = "http://localhost:3000";

export type ProjectSize = "small" | "medium" | "large";
export const PROJECT_SIZES: ProjectSize[] = ["small", "medium", "large"];
export const DEFAULT_ROWS: Record<ProjectSize, number> = { small: 100_000, medium: 1_000_000, large: 10_000_000 };
export const HUGE_ROWS = 100_000_000;

/** Rows per generator insert: keeps each request short and the merge backlog bounded. */
export const CHUNK_ROWS = 5_000_000;
/** How far back the generated timestamps reach. */
export const SPAN_DAYS = 30;
export const REGISTRY_TIMEOUT_MS = 10 * 60 * 1000;

export const EVENT_NAMES = vocabulary.eventNames;
export const ENVIRONMENTS = vocabulary.environments;
export const REGIONS = vocabulary.regions;
export const PLATFORMS = vocabulary.platforms;
export const COUNTRIES = vocabulary.countries;
