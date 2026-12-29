import { isServer, type QueryClient } from "@tanstack/react-query"
import { api } from "@/lib/http/api"
import { requireData } from "@/lib/http/api-request"
import { ApiError } from "@/lib/http/api-error"
import { type BatchOutcome, createBatcher } from "@/lib/http/query-batcher"
import type { components } from "@/api/schema"

type QueryRequest = components["schemas"]["QueryRequest"]
type QueryResponse = components["schemas"]["QueryResponse"]

/** The server's `prism.query.batch.max-queries` default; a longer batch is sent as several requests. */
const maxBatchQueries = 50

/** Leaves room for the rest of the body below the server's `prism.web.max-json-body-size` default of 256 KB. */
const maxBatchBytes = 250 * 1024

const encoder = new TextEncoder()

/** How long a query waits for the others issued around it. The server renders from one tick, so it does not wait. */
const batchWindowMs = isServer ? 0 : 10

type Batcher = ReturnType<typeof createBatcher<QueryRequest, QueryResponse>>

const batchers = new WeakMap<QueryClient, Map<string, Batcher>>()

function batcherOf(client: QueryClient, projectId: string): Batcher {
	let byProject = batchers.get(client)
	if (!byProject) {
		byProject = new Map()
		batchers.set(client, byProject)
	}
	let batcher = byProject.get(projectId)
	if (!batcher) {
		batcher = createBatcher({
			windowMs: batchWindowMs,
			maxSize: maxBatchQueries,
			maxBytes: maxBatchBytes,
			bytesOf: (query) => encoder.encode(JSON.stringify(query)).length + 1,
			run: async (queries, signal) => {
				const { results } = requireData(
					await api.POST("/api/v1/projects/{projectId}/query/batch", {
						params: { path: { projectId } },
						body: { queries },
						signal,
					})
				)
				return results.map((result): BatchOutcome<QueryResponse> =>
					result.response
						? { ok: true, value: result.response }
						: {
								ok: false,
								error: new ApiError(
									result.error?.status ?? 500,
									result.error?.code,
									result.error?.detail ?? "Something went wrong. Try again."
								),
							}
				)
			},
		})
		byProject.set(projectId, batcher)
	}
	return batcher
}

/**
 * Runs a query through the batch endpoint, together with every other query of the same project and query client
 * issued within a few milliseconds. The client key keeps the queries of two server-rendered visitors apart, since the
 * batch is sent with the session of the request that started it.
 *
 * @throws ApiError with the status and code the query would have failed with on its own
 */
export function batchedQuery(
	client: QueryClient,
	projectId: string,
	query: QueryRequest,
	signal: AbortSignal | undefined
): Promise<QueryResponse> {
	return batcherOf(client, projectId).load(query, signal)
}
