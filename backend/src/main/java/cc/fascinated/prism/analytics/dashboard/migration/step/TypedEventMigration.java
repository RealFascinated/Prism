package cc.fascinated.prism.analytics.dashboard.migration.step;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import cc.fascinated.prism.common.validation.VariableReferences;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 19 to 20: an actor ID is only unique within its kind, so event queries and actor-ID variables name the kind
 * they mean. Stored dashboards predate kinds, so this step sets the generic kind, {@code actor} (the one every project
 * has) wherever an actor ID is read as a field, which covers a filter, group, property,
 * metric, inner or cohort filter on {@code actor_id}, plus every actor-ID variable and every query filtered by one.
 * A string that only happens to equal an actor ID is left alone. {@code usage} and {@code metrics} queries read no
 * actors and are left alone too.
 */
@Component
public class TypedEventMigration implements DashboardMigration {

	@Override
	public int fromVersion() {
		return 19;
	}

	@Override
	public void apply(ObjectNode document) {
		Set<String> actorVariableNames = new HashSet<>();
		for (JsonNode variable : document.path("variables")) {
			if (variable instanceof ObjectNode variableObject
				&& QueryCompiler.ACTOR_FIELD.equals(variable.path("property").asString())) {
				variableObject.put(QueryCompiler.ACTOR_KIND_FIELD, ActorKindNames.GENERIC);
				actorVariableNames.add(variable.path("name").asString());
			}
		}
		for (JsonNode panel : document.path("panels")) {
			if (panel.path("query") instanceof ObjectNode query && isEventQuery(query)
				&& (readsActorId(query) || bindsActorVariable(query.path("filters"), actorVariableNames)
					|| bindsActorVariable(query.path("cohort").path("filters"), actorVariableNames))) {
				query.put(QueryCompiler.ACTOR_KIND_FIELD, ActorKindNames.GENERIC);
			}
		}
	}

	/**
	 * Whether a query reads events, the only source that has actors.
	 *
	 * @param query a panel query
	 * @return {@code true} for the {@code events} source, which is the default
	 */
	private static boolean isEventQuery(ObjectNode query) {
		return "events".equals(query.path("source").asString("events"));
	}

	/**
	 * Whether any field of the query, including its inner and cohort stages, names {@code actor_id}.
	 *
	 * @param query an events query
	 * @return {@code true} when an actor ID is read as a field
	 */
	private static boolean readsActorId(ObjectNode query) {
		if (QueryCompiler.ACTOR_FIELD.equals(query.path("property").asString())
			|| containsActorField(query.path("group_by"))
			|| filtersReadActorId(query.path("filters"))
			|| filtersReadActorId(query.path("cohort").path("filters"))
			|| QueryCompiler.ACTOR_FIELD.equals(query.path("inner").path("property").asString())
			|| containsActorField(query.path("inner").path("group_by"))) {
			return true;
		}
		for (JsonNode metric : query.path("metrics")) {
			if (QueryCompiler.ACTOR_FIELD.equals(metric.path("property").asString())) {
				return true;
			}
		}
		return false;
	}

	private static boolean containsActorField(JsonNode fields) {
		for (JsonNode field : fields) {
			if (QueryCompiler.ACTOR_FIELD.equals(field.asString())) {
				return true;
			}
		}
		return false;
	}

	private static boolean filtersReadActorId(JsonNode filters) {
		for (JsonNode filter : filters) {
			if (QueryCompiler.ACTOR_FIELD.equals(filter.path("property").asString())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether a filter takes its value from an actor-ID variable, which makes the query's kind the variable's kind.
	 *
	 * @param filters the filters of a query or of its cohort
	 * @param actorVariableNames the names of the variables that hold actor IDs
	 * @return {@code true} when one filter value is a reference to such a variable
	 */
	private static boolean bindsActorVariable(JsonNode filters, Set<String> actorVariableNames) {
		for (JsonNode filter : filters) {
			Matcher reference = VariableReferences.REFERENCE.matcher(filter.path("value").asString(""));
			if (reference.matches() && actorVariableNames.contains(reference.group(1))) {
				return true;
			}
		}
		return false;
	}
}
