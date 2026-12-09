package cc.fascinated.prism.analytics.registry.repository;

import cc.fascinated.prism.analytics.registry.dto.EventNameResponse;
import cc.fascinated.prism.analytics.registry.model.EventDefinitionId;
import cc.fascinated.prism.analytics.registry.model.EventDefinitionRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface EventDefinitionRepository extends JpaRepository<EventDefinitionRow, EventDefinitionId> {

	/**
	 * Records an event name, keeping the earliest first sighting and the latest last sighting.
	 *
	 * @param projectId the project
	 * @param eventName the event name
	 * @param firstSeen when the name was first received in the scanned batch
	 * @param lastSeen when it was last received in the scanned batch
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO event_definitions (project_id, event_name, first_seen, last_seen)
		VALUES (:projectId, :eventName, :firstSeen, :lastSeen)
		ON CONFLICT (project_id, event_name) DO UPDATE SET
			first_seen = LEAST(event_definitions.first_seen, EXCLUDED.first_seen),
			last_seen = GREATEST(event_definitions.last_seen, EXCLUDED.last_seen)""")
	void upsert(UUID projectId, String eventName, Instant firstSeen, Instant lastSeen);

	/**
	 * Finds the newest sighting recorded for a project, which is where the next refresh resumes.
	 *
	 * @param projectId the project
	 * @return the newest {@code last_seen}, empty when nothing is recorded yet
	 */
	@Query("SELECT MAX(e.lastSeen) FROM EventDefinitionRow e WHERE e.id.projectId = :projectId")
	Optional<Instant> findNewestSighting(UUID projectId);

	/**
	 * Lists event names that start with a prefix, ignoring case. The match is plain text, so {@code %} and
	 * {@code _} have no special meaning.
	 *
	 * @param projectId the project
	 * @param prefix the prefix; empty for every name
	 * @param page the number of names to return
	 */
	@Query("""
		SELECT new cc.fascinated.prism.analytics.registry.dto.EventNameResponse(e.id.eventName, e.firstSeen, e.lastSeen)
		FROM EventDefinitionRow e
		WHERE e.id.projectId = :projectId AND locate(lower(:prefix), lower(e.id.eventName)) = 1
		ORDER BY e.id.eventName""")
	List<EventNameResponse> findByPrefix(UUID projectId, String prefix, Pageable page);
}
