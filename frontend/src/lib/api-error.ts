export class ApiError extends Error {
	constructor(
		readonly status: number,
		readonly code: string | undefined,
		message: string,
		readonly retryAfterSeconds?: number
	) {
		super(message)
	}
}

export const invalidLinkMessage = "This link is invalid or already used."

export const invalidDomainMessage = "Enter a host like play.example.com."

export const invalidVoteSiteMessage =
	"Use the service name from NuVotifier: letters, numbers, spaces, dots, dashes or underscores."

export function toApiError(error: unknown, response: Response): ApiError {
	const body = (error ?? {}) as { code?: string; detail?: string }
	const retryAfter = Number(response.headers.get("Retry-After"))
	return new ApiError(
		response.status,
		body.code,
		body.detail ?? "Something went wrong. Try again.",
		Number.isFinite(retryAfter) && retryAfter > 0 ? retryAfter : undefined
	)
}

export function errorMessage(error: unknown): string {
	if (error instanceof ApiError) {
		switch (error.code) {
			case "invalid_credentials":
				return "Wrong email or password."
			case "account_locked": {
				const minutes = error.retryAfterSeconds
					? Math.ceil(error.retryAfterSeconds / 60)
					: undefined
				return minutes
					? `Too many failed attempts. Try again in ${minutes} minute${minutes === 1 ? "" : "s"}.`
					: "Too many failed attempts. Try again later."
			}
			case "invalid_two_factor_code":
				return "That code isn't right."
			case "invalid_challenge":
				return "Your sign-in expired. Log in again."
			case "invalid_password":
				return "Wrong password."
			case "two_factor_already_enabled":
				return "Two-factor authentication is already on."
			case "two_factor_not_enabled":
				return "Two-factor authentication is not on."
			case "two_factor_setup_required":
				return "Start setup again to get a new QR code."
			case "email_not_verified":
				return "Verify your email to sign in."
			case "invalid_token":
				return invalidLinkMessage
			case "token_expired":
				return "This link has expired."
			case "setup_completed":
				return "Setup is already done. Log in instead."
			case "forbidden":
				return "You do not have permission to do this."
			case "project_archived":
				return "This project is archived. Unarchive it to make changes."
			case "project_not_archived":
				return "Archive the project before deleting it."
			case "project_not_found":
				return "This project no longer exists."
			case "org_not_found":
				return "This organisation no longer exists."
			case "slug_taken":
				return "This slug is already in use. Pick another."
			case "last_owner":
				return "Make someone else an owner before leaving."
			case "cannot_change_own_role":
				return "You can't change your own role."
			case "already_member":
				return "This person is already a member."
			case "member_not_found":
				return "This member no longer exists."
			case "name_taken":
				return "This name is already in use. Pick another."
			case "dashboard_not_found":
				return "This dashboard no longer exists."
			case "version_conflict":
				return "Someone else changed this. Reload to see their changes."
			case "revision_not_found":
				return "This revision no longer exists."
			case "revision_not_restorable":
				return "This revision can't be restored."
			case "token_limit_reached":
				return "You have too many access tokens. Revoke one first."
			case "token_not_found":
				return "This token no longer exists."
			case "api_key_not_found":
				return "This API key no longer exists."
			case "invite_already_member":
				return "They're already a member."
			case "sign_in_required":
				return "Sign in to accept this invite."
			case "wrong_account":
				return "Sign in with the invited email to accept."
			case "password_required":
				return "Choose a password."
			case "invalid_project_grants":
				return "Pick each project only once, and leave projects out for admins."
			case "invite_not_found":
				return "This invite no longer exists."
			case "invalid_origins":
				return "Public keys need at least one origin like https://example.com. Secret keys cannot have origins."
			case "invalid_audit_query":
				return "Those filters aren't valid. Adjust them and try again."
			case "invalid_domain":
				return invalidDomainMessage
			case "reserved_domain":
				return "This host is reserved and can't be listed."
			case "domain_exists":
				return "This host is already listed."
			case "domain_limit_reached":
				return "You can list up to 100 domains. Remove one first."
			case "domain_not_found":
				return "This domain no longer exists."
			case "vote_site_exists":
				return "This vote site is already added."
			case "vote_site_not_found":
				return "This vote site no longer exists."
			case "vote_site_limit_reached":
				return "You can add up to 25 vote sites. Remove one first."
			case "invalid_vote_site":
				return invalidVoteSiteMessage
			case "invalid_reporter":
				return "Pick a server in this project to receive the votes."
			default:
				return error.message
		}
	}
	return "Could not reach the server. Try again."
}
