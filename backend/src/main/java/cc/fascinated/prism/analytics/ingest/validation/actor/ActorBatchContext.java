package cc.fascinated.prism.analytics.ingest.validation.actor;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What the event validator needs to know about one batch, resolved once before any event is checked.
 *
 * @param keyKind      the kind of the key that sent the batch
 * @param rulesByKind  the published rules of the actor kinds the batch names and the project enables
 * @param catalogue    what the project's pack says about events
 * @param browserAddress the address of the browser that sent the batch, present only for an authenticated PUBLIC key
 *                       whose request carried a trusted forwarded address
 * @param projectId the project the batch was sent to
 */
public record ActorBatchContext(ApiKeyKind keyKind, Map<String, ActorRules> rulesByKind, IngestCatalogue catalogue,
	Optional<String> browserAddress, UUID projectId) {
}
