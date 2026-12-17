package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.shared.CompiledQuery;
import cc.fascinated.prism.analytics.query.compiler.shared.FilterSql;
import cc.fascinated.prism.analytics.query.compiler.metric.MetricQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.shared.QuerySource;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryWindows;
import cc.fascinated.prism.analytics.query.compiler.shared.TableColumns;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.util.Optional;
import java.util.UUID;

/**
 * Builds a {@link QueryCompiler} with its collaborators for tests that run without Spring.
 */
public final class QueryCompilers {

	/**
	 * Wires a compiler from the two property sets it reads.
	 *
	 * @param queryProperties  the query limits
	 * @param ingestProperties the ingest limits
	 */
	public static QueryCompiler create(QueryProperties queryProperties, IngestProperties ingestProperties) {
		QueryWindows windows = new QueryWindows(queryProperties);
		FilterSql filterSql = new FilterSql(queryProperties, ingestProperties);
		TableColumns tableColumns = new TableColumns(queryProperties);
		return new QueryCompiler(queryProperties, ingestProperties, windows, filterSql, tableColumns,
			new MetricQueryCompiler(queryProperties, ingestProperties, windows, filterSql, tableColumns),
			(projectId, serverId) -> Optional.empty());
	}

	/**
	 * Compiles a request at the source it names, with no metric kind, as a test that starts from a request does.
	 *
	 * @param projectId the project the access check returned
	 * @param request   the query
	 * @return the compiled query
	 */
	public static CompiledQuery compile(QueryCompiler compiler, UUID projectId, QueryRequest request) {
		return compiler.compile(projectId, QuerySource.of(request.source()), request, null);
	}
}
