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

export const EVENT_NAMES = [
	"page_view", "session_start", "session_end", "button_click", "login", "logout", "signup", "purchase", "add_to_cart",
	"remove_from_cart", "checkout_start", "checkout_complete", "search", "api_request", "api_error", "player_join",
	"player_leave", "player_death", "chunk_load", "tick_lag", "item_craft", "command_run", "chat_message", "server_start",
	"server_stop", "backup_complete", "file_upload", "file_download", "notification_sent", "error_reported",
];
export const ENVIRONMENTS = ["prod", "staging", "dev"];
export const REGIONS = ["us-east", "us-west", "eu-west", "eu-central", "ap-south", "ap-northeast", "sa-east", "af-south"];
export const PLATFORMS = ["linux", "windows", "macos", "android", "ios"];
export const COUNTRIES = [
	"US", "GB", "DE", "FR", "NL", "SE", "NO", "FI", "DK", "PL", "ES", "IT", "PT", "BR", "AR", "MX", "CA", "AU", "NZ", "JP",
	"KR", "IN", "SG", "ID", "TR", "ZA", "EG", "NG", "UA", "CZ",
];
