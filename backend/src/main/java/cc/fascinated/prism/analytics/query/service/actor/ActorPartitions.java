package cc.fascinated.prism.analytics.query.service.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.query.compiler.actor.ActorPartition;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScope;
import cc.fascinated.prism.analytics.query.compiler.shared.server.ServerScopeResolver;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import cc.fascinated.prism.analytics.query.dto.QueryRequest;
import java.util.List;
import java.util.UUID;

/**
 * Reads which partition an actor request selects. A {@code server_scope} selects a server and every event a proxy routed
 * to it, the same way the events source counts a server; a partition filter selects the partition's own events only.
 */
public final class ActorPartitions {

	private static final String PARTITION_OPERATOR = "eq";

	/**
	 * Reads the partition of a request.
	 *
	 * @param resolver  resolves a {@code server_scope} to its server and the names routed to it
	 * @param projectId the project the request runs in
	 * @param rules     the kind's rules, which name the partition key
	 * @param request   the query from the caller
	 * @return the selected partition, or {@code null} when the request selects every partition
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the request names both a
	 *                      {@code server_scope} and a partition filter, names no server of the project, or filters on
	 *                      anything but the partition
	 */
	public static ActorPartition select(ServerScopeResolver resolver, UUID projectId, ActorRules rules,
		QueryRequest request) {
		boolean filtered = request.filters() != null && !request.filters().isEmpty();
		if (request.serverScope() != null) {
			if (filtered) {
				throw QueryErrors.invalid("server_scope cannot be combined with a filter on the actors source");
			}
			return selectServer(resolver, projectId, request.serverScope());
		}
		String value = partitionValue(rules, request.filters());
		return value == null ? null : new ActorPartition(value, List.of());
	}

	/**
	 * Reads the partition a {@code server_scope} selects, for a read that takes the server as its only narrowing.
	 *
	 * @param resolver    resolves the server and the names routed to it
	 * @param projectId   the project the request runs in
	 * @param serverScope the server's id, or {@code null} for every partition
	 * @return the server's partition, or {@code null} when no server is given
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} when the id names no server of the project
	 */
	public static ActorPartition selectServer(ServerScopeResolver resolver, UUID projectId, String serverScope) {
		if (serverScope == null) {
			return null;
		}
		ServerScope scope = ServerScope.resolve(resolver, projectId, serverScope);
		return new ActorPartition(scope.serverId().toString(), scope.alternateNames());
	}

	/**
	 * Reads the partition filter. The only filter an actor query takes is an equality on the kind's partition key.
	 *
	 * @return the partition value, or {@code null} when no filter is given
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for any other filter
	 */
	private static String partitionValue(ActorRules rules, List<QueryFilter> filters) {
		if (filters == null || filters.isEmpty()) {
			return null;
		}
		if (filters.size() != 1) {
			throw QueryErrors.invalid("the actors source takes at most one filter, on the partition");
		}
		QueryFilter filter = filters.getFirst();
		if (filter == null || rules.partition() == null || !rules.partition().equals(filter.property())
			|| !PARTITION_OPERATOR.equals(filter.op())) {
			throw QueryErrors.invalid("the actors source filters only on the partition with eq");
		}
		if (!(filter.value() instanceof String value)) {
			throw QueryErrors.invalid("the partition filter value must be a string");
		}
		return value;
	}
}
