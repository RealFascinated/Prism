package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.config.QueryBatchProperties;
import cc.fascinated.prism.analytics.query.dto.batch.BatchQueryError;
import cc.fascinated.prism.analytics.query.dto.batch.BatchQueryRequest;
import cc.fascinated.prism.analytics.query.dto.batch.BatchQueryResponse;
import cc.fascinated.prism.analytics.query.dto.batch.BatchQueryResult;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Answers many queries of one project in one request. The caller is authorised once and every item runs through the
 * same path as a single query, against the project that check returned. What the items need to know about the project
 * is read once for the whole batch, identical items run once, and the rest run concurrently on virtual threads, at
 * most {@code prism.query.batch.concurrency} at a time so a batch cannot take every query connection. One item that
 * fails is reported in its own slot and does not fail the others.
 */
@Service
public class QueryBatchService {

	private static final Logger LOGGER = LoggerFactory.getLogger(QueryBatchService.class);

	private final QueryService queryService;
	private final QueryBatchProperties properties;
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	public QueryBatchService(QueryService queryService, QueryBatchProperties properties) {
		this.queryService = queryService;
		this.properties = properties;
	}

	@PreDestroy
	void shutdown() {
		executor.shutdown();
	}

	/**
	 * Runs the queries of a batch.
	 *
	 * @param userId    the caller
	 * @param projectId the project every query runs against
	 * @param request   the queries
	 * @return one outcome per query, in request order
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_query} for an empty batch or a missing
	 * query, 400 {@code batch_too_large} for more queries than the limit
	 */
	public BatchQueryResponse query(UUID userId, UUID projectId, BatchQueryRequest request) {
		List<QueryRequest> queries = request.queries();
		if (queries == null || queries.isEmpty() || queries.contains(null)) {
			throw QueryErrors.invalid("queries must hold at least one query");
		}
		if (queries.size() > properties.maxQueries()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "batch_too_large",
				"A batch holds at most " + properties.maxQueries() + " queries");
		}
		ProjectView project = queryService.authorise(userId, projectId);
		Map<QueryRequest, CompletableFuture<BatchQueryResult>> distinct = new LinkedHashMap<>();
		queries.forEach((query) -> distinct.put(query, null));
		QueryLookups lookups = queryService.lookupsFor(project.getId(), distinct.keySet());
		Semaphore permits = new Semaphore(properties.concurrency());
		distinct.replaceAll((query, none) -> CompletableFuture.supplyAsync(() -> runGuarded(permits, project, query, lookups),
			executor));
		List<BatchQueryResult> results = new ArrayList<>(queries.size());
		for (QueryRequest query : queries) {
			results.add(distinct.get(query).join());
		}
		return new BatchQueryResponse(results);
	}

	private BatchQueryResult runGuarded(Semaphore permits, ProjectView project, QueryRequest query, QueryLookups lookups) {
		try {
			permits.acquire();
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return failed(ApiException.serverBusy(interrupted));
		}
		try {
			return new BatchQueryResult(queryService.run(project, query, lookups), null);
		} catch (ApiException exception) {
			return failed(exception);
		} catch (RuntimeException exception) {
			LOGGER.error("Batch query failed", exception);
			return new BatchQueryResult(null, new BatchQueryError(HttpStatus.INTERNAL_SERVER_ERROR.value(), "internal_error",
				"Something went wrong. Try again later"));
		} finally {
			permits.release();
		}
	}

	private static BatchQueryResult failed(ApiException exception) {
		return new BatchQueryResult(null, new BatchQueryError(exception.getStatus().value(), exception.getCode(),
			exception.getMessage()));
	}
}
