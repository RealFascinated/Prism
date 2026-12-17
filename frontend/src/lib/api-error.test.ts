import { describe, expect, test } from "bun:test"
import { ApiError, errorMessage } from "./api-error"

const domainErrorCodes = [
	"invalid_domain",
	"reserved_domain",
	"domain_exists",
	"domain_limit_reached",
	"domain_not_found",
]

describe("domain error messages", () => {
	test.each(domainErrorCodes)(
		"%s shows a short message instead of the backend detail",
		(code) => {
			const backendDetail = "internal detail from the server"
			expect(errorMessage(new ApiError(400, code, backendDetail))).not.toBe(
				backendDetail
			)
		}
	)
})
