import { describe, expect, test } from "bun:test"
import { ApiError, errorMessage } from "@/lib/http/api-error"

const listingErrorCodes = [
	"invalid_domain",
	"reserved_domain",
	"domain_exists",
	"domain_limit_reached",
	"domain_not_found",
	"vote_site_exists",
	"vote_site_not_found",
	"vote_site_limit_reached",
	"invalid_vote_site",
	"invalid_reporter",
]

describe("listing error messages", () => {
	test.each(listingErrorCodes)(
		"%s shows a short message instead of the backend detail",
		(code) => {
			const backendDetail = "internal detail from the server"
			expect(errorMessage(new ApiError(400, code, backendDetail))).not.toBe(
				backendDetail
			)
		}
	)
})
