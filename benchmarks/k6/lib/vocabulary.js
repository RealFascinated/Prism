/** Value sets that match what the seeder wrote, so filters and group-bys hit data that exists. */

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
