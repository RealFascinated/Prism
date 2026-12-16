package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import com.networknt.schema.Schema;
import java.util.Map;

/**
 * What the event validator needs to know about one batch, resolved once before any event is checked.
 *
 * @param keyKind      the kind of the key that sent the batch
 * @param rulesByKind  the published rules of the actor kinds the batch names and the project enables
 * @param eventsByName the event catalogue of the project's pack
 * @param propertySchemas the compiled property schema of each catalogued event that declares one
 */
public record ActorBatchContext(ApiKeyKind keyKind, Map<String, ActorRules> rulesByKind,
	Map<String, EventDescriptor> eventsByName, Map<String, Schema> propertySchemas) {
}
