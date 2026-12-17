package cc.fascinated.prism.analytics.query.compiler.actor;

import com.clickhouse.client.api.query.QuerySettings;
import java.util.Map;

/**
 * One ClickHouse statement of a compiled actor query. Every request value is in {@code parameters}; the SQL holds
 * only names the compiler chose. {@code settings} carry the read guardrails, so no statement runs unbounded.
 *
 * @param name       what the statement computes, so the caller can tell its rows apart
 * @param sql        the parameterised SQL
 * @param parameters the values of the named parameters in {@code sql}
 * @param settings   the guardrails the read runs under: execution time, memory and rows read
 */
public record ActorStatement(String name, String sql, Map<String, Object> parameters, QuerySettings settings) {
}
