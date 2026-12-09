package cc.fascinated.prism.analytics.registry.repository;

import cc.fascinated.prism.analytics.registry.dto.PropertyResponse;
import cc.fascinated.prism.analytics.registry.model.PropertyDefinitionId;
import cc.fascinated.prism.analytics.registry.model.PropertyDefinitionRow;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface PropertyDefinitionRepository extends JpaRepository<PropertyDefinitionRow, PropertyDefinitionId> {

	/**
	 * Records a property key of an event, merging the observed types with those already known.
	 *
	 * @param projectId the project
	 * @param eventName the event name
	 * @param key the property key
	 * @param types the observed types joined by commas
	 * @param firstSeen when the key was first received in the scanned batch
	 * @param lastSeen when it was last received in the scanned batch
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO property_definitions (project_id, event_name, key, observed_types, first_seen, last_seen)
		VALUES (:projectId, :eventName, :key, string_to_array(:types, ','), :firstSeen, :lastSeen)
		ON CONFLICT (project_id, event_name, key) DO UPDATE SET
			observed_types = (SELECT array_agg(DISTINCT type ORDER BY type)
				FROM unnest(property_definitions.observed_types || EXCLUDED.observed_types) AS type),
			first_seen = LEAST(property_definitions.first_seen, EXCLUDED.first_seen),
			last_seen = GREATEST(property_definitions.last_seen, EXCLUDED.last_seen)""")
	void upsert(UUID projectId, String eventName, String key, String types, Instant firstSeen, Instant lastSeen);

	/**
	 * Lists a project's property keys with the event they belong to.
	 *
	 * @param projectId the project
	 * @param eventName only keys of this event; empty for all events
	 * @param page the number of keys to return
	 */
	@Query("""
		SELECT new cc.fascinated.prism.analytics.registry.dto.PropertyResponse(p.id.eventName, p.id.key, p.observedTypes,
			p.firstSeen, p.lastSeen)
		FROM PropertyDefinitionRow p
		WHERE p.id.projectId = :projectId AND (:eventName = '' OR p.id.eventName = :eventName)
		ORDER BY p.id.eventName, p.id.key""")
	List<PropertyResponse> findOfProject(UUID projectId, String eventName, Pageable page);
}
