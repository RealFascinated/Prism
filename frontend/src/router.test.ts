import { expect, test } from "bun:test"
import { getRouter } from "./router"

test("regression: a query that failed on the server is not sent to the browser", async () => {
	const router = getRouter()
	const { queryClient } = router.options.context
	await queryClient.prefetchQuery({
		queryKey: ["failed"],
		queryFn: () => Promise.reject(new Error("unavailable")),
	})
	await queryClient.prefetchQuery({
		queryKey: ["loaded"],
		queryFn: () => Promise.resolve(1),
	})
	router.serverSsr = {
		onRenderFinished: () => {},
	} as unknown as typeof router.serverSsr

	const dehydrated = (await router.options.dehydrate?.()) as unknown as {
		query: { initial: { queryKey: string[] }[] }
	}

	expect(dehydrated.query.initial.map((query) => query.queryKey)).toEqual([
		["loaded"],
	])
})
