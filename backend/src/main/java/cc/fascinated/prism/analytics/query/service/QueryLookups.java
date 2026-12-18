package cc.fascinated.prism.analytics.query.service;

import cc.fascinated.prism.analytics.ingest.validation.MetricKind;
import cc.fascinated.prism.common.exception.ApiException;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;

/**
 * What the queries of one request need to know about their project, read once so that a batch does not repeat the
 * lookups for every item.
 *
 * @param metricKinds        the kind of each metric the queries name
 * @param enabledActorKinds  the actor kinds the queries name that the project enables
 */
public record QueryLookups(Map<String, MetricKind> metricKinds, Set<String> enabledActorKinds) {

	/**
	 * Checks that the project enables the actor kind a query names. Runs after the query compiled, so a malformed kind is
	 * reported as such first; a kind the project does not enable is rejected rather than answered with no rows.
	 *
	 * @param actorKind the kind from the request, or {@code null} when it names none
	 * @throws ApiException 400 {@code unknown_actor_kind} when the project does not enable the kind
	 */
	void requireEnabledActorKind(String actorKind) {
		if (actorKind != null && !enabledActorKinds.contains(actorKind)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "unknown_actor_kind", "actor_kind is not enabled for this project");
		}
	}
}
