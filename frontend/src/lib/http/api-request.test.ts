import { expect, test } from "bun:test"
import { requireData } from "@/lib/http/api-request"

test("a response without data is an error instead of an empty result", () => {
	expect(() =>
		requireData({
			error: { title: "Nope" },
			response: new Response(null, { status: 500 }),
		})
	).toThrow()
})
