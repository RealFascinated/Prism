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
	 * Records the property keys of one scanned page in one statement, merging each key's observed types with those
	 * already known. The arrays are parallel, one entry per key, and a page never names the same event and key twice.
	 *
	 * @param projectId the project
	 * @param eventNames the event of each key
	 * @param keys the property keys
	 * @param types the observed types of each key, joined by commas
	 * @param firstSeen when each key was first received in the scanned page
	 * @param lastSeen when each key was last received in the scanned page
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO property_definitions (project_id, event_name, key, observed_types, first_seen, last_seen)
		SELECT :projectId, scanned.event_name, scanned.key, string_to_array(scanned.types, ','), scanned.first_seen,
			scanned.last_seen
		FROM unnest(CAST(:eventNames AS text[]), CAST(:keys AS text[]), CAST(:types AS text[]),
			CAST(:firstSeen AS timestamptz[]), CAST(:lastSeen AS timestamptz[]))
			AS scanned(event_name, key, types, first_seen, last_seen)
		ON CONFLICT (project_id, event_name, key) DO UPDATE SET
			observed_types = (SELECT array_agg(DISTINCT type ORDER BY type)
				FROM unnest(property_definitions.observed_types || EXCLUDED.observed_types) AS type),
			first_seen = LEAST(property_definitions.first_seen, EXCLUDED.first_seen),
			last_seen = GREATEST(property_definitions.last_seen, EXCLUDED.last_seen)
		WHERE EXCLUDED.first_seen < property_definitions.first_seen OR EXCLUDED.last_seen > property_definitions.last_seen
			OR NOT property_definitions.observed_types @> EXCLUDED.observed_types""")
	void upsertAll(UUID projectId, String[] eventNames, String[] keys, String[] types, Instant[] firstSeen,
		Instant[] lastSeen);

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
