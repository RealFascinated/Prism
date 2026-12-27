package cc.fascinated.prism.analytics.dashboard.migration.step;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;
import cc.fascinated.prism.analytics.query.compiler.shared.QueryCompiler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version 20 to 21: a panel query or variable whose {@code actor_kind} is {@code generic} names the generic kind
 * {@code actor}.
 * <p>
 * Version 20 wrote the generic preset's id instead of its kind. No preset enables a kind called {@code generic}, so the
 * rewrite needs no project data; any other kind name is left alone.
 */
@Component
public class GenericKindMigration implements DashboardMigration {

	private static final String PRESET_ID = "generic";

	@Override
	public int fromVersion() {
		return 20;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode variable : document.path("variables")) {
			rewrite(variable);
		}
		for (JsonNode panel : document.path("panels")) {
			rewrite(panel.path("query"));
		}
	}

	private static void rewrite(JsonNode holder) {
		if (holder instanceof ObjectNode object && PRESET_ID.equals(object.path(QueryCompiler.ACTOR_KIND_FIELD).asString())) {
			object.put(QueryCompiler.ACTOR_KIND_FIELD, ActorKindNames.GENERIC);
		}
	}
}
