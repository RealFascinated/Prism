package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.FilterSql;
import cc.fascinated.prism.analytics.query.compiler.MetricQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.QueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.QueryWindows;
import cc.fascinated.prism.analytics.query.compiler.TableColumns;
import cc.fascinated.prism.analytics.query.config.QueryProperties;

/**
 * Builds a {@link QueryCompiler} with its collaborators for tests that run without Spring.
 */
public final class QueryCompilers {

	/**
	 * Wires a compiler from the two property sets it reads.
	 *
	 * @param queryProperties  the query limits
	 * @param ingestProperties the ingest limits
	 * @return the compiler
	 */
	public static QueryCompiler create(QueryProperties queryProperties, IngestProperties ingestProperties) {
		QueryWindows windows = new QueryWindows(queryProperties);
		FilterSql filterSql = new FilterSql(queryProperties, ingestProperties);
		TableColumns tableColumns = new TableColumns(queryProperties);
		return new QueryCompiler(queryProperties, ingestProperties, windows, filterSql, tableColumns,
			new MetricQueryCompiler(queryProperties, ingestProperties, windows, filterSql, tableColumns));
	}
}
