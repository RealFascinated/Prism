package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.clickhouse.MetricRetentionProperties;
import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.FilterSql;
import cc.fascinated.prism.analytics.query.compiler.MetricQueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.QueryCompiler;
import cc.fascinated.prism.analytics.query.compiler.QueryWindows;
import cc.fascinated.prism.analytics.query.compiler.TableColumns;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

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
		return create(queryProperties, ingestProperties, new MetricRetentionProperties(14, 90, 400),
			Clock.fixed(Instant.parse("2026-03-02T12:00:00Z"), ZoneOffset.UTC));
	}

	/**
	 * Wires a compiler with the metric retention and the current time its table queries pick tables by.
	 *
	 * @param queryProperties  the query limits
	 * @param ingestProperties the ingest limits
	 * @param retention        how long each metric table family is kept
	 * @param clock            the time source
	 * @return the compiler
	 */
	public static QueryCompiler create(QueryProperties queryProperties, IngestProperties ingestProperties,
		MetricRetentionProperties retention, Clock clock) {
		QueryWindows windows = new QueryWindows(queryProperties);
		FilterSql filterSql = new FilterSql(queryProperties, ingestProperties);
		TableColumns tableColumns = new TableColumns(queryProperties);
		return new QueryCompiler(queryProperties, ingestProperties, windows, filterSql, tableColumns,
			new MetricQueryCompiler(queryProperties, ingestProperties, windows, filterSql, tableColumns, retention, clock));
	}
}
