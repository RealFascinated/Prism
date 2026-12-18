package cc.fascinated.prism.analytics.ingest.validation;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import com.networknt.schema.Schema;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What the event validator needs to know about one batch, resolved once before any event is checked.
 *
 * @param keyKind      the kind of the key that sent the batch
 * @param rulesByKind  the published rules of the actor kinds the batch names and the project enables
 * @param eventsByName the event catalogue of the project's pack
 * @param propertySchemas the compiled property schema of each catalogued event that declares one
 * @param browserAddress the address of the browser that sent the batch, present only for an authenticated PUBLIC key
 *                       whose request carried a trusted forwarded address
 * @param projectId the project the batch was sent to
 * @param managedKeys the registry of each event property whose values must name registered entities
 * @param managedKeyOwners the event property that must name each managed key's owner, for the keys that declare one
 * @param fieldSets the field and layer sets of the catalogue
 */
public record ActorBatchContext(ApiKeyKind keyKind, Map<String, ActorRules> rulesByKind,
	Map<String, EventDescriptor> eventsByName, Map<String, Schema> propertySchemas, Optional<String> browserAddress,
	UUID projectId, Map<String, ManagedKeyRegistry> managedKeys, Map<String, String> managedKeyOwners,
	PackFieldSets fieldSets) {

	/**
	 * Builds the context of a batch and indexes its event catalogue once.
	 */
	public ActorBatchContext(ApiKeyKind keyKind, Map<String, ActorRules> rulesByKind,
		Map<String, EventDescriptor> eventsByName, Map<String, Schema> propertySchemas,
		Optional<String> browserAddress, UUID projectId, Map<String, ManagedKeyRegistry> managedKeys,
		Map<String, String> managedKeyOwners) {
		this(keyKind, rulesByKind, eventsByName, propertySchemas, browserAddress, projectId, managedKeys,
			managedKeyOwners, new PackFieldSets(eventsByName));
	}
}
