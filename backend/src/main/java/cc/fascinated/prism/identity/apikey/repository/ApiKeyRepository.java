package cc.fascinated.prism.identity.apikey.repository;

import cc.fascinated.prism.identity.apikey.model.ActiveApiKey;
import cc.fascinated.prism.identity.apikey.model.ApiKeyRow;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface ApiKeyRepository extends JpaRepository<ApiKeyRow, UUID> {

	/**
	 * Finds a non-revoked key by its hash with the project fields authentication needs, as one row and without loading
	 * either entity.
	 *
	 * @param keyHash the SHA-256 of the raw API key
	 */
	@Query("SELECT new cc.fascinated.prism.identity.apikey.model.ActiveApiKey(k.id, p.id, k.kind, k.allowedOrigins, "
		+ "k.lastUsedAt, p.retentionDays, p.type, p.archivedAt, "
		+ "(SELECT r.ingestPaused FROM EventsRebuildRow r WHERE r.id = 1)) "
		+ "FROM ApiKeyRow k JOIN k.project p WHERE k.keyHash = :keyHash AND k.revokedAt IS NULL")
	Optional<ActiveApiKey> findActiveByKeyHash(byte[] keyHash);

	@Query("SELECT k FROM ApiKeyRow k WHERE k.project.id = :projectId ORDER BY k.createdAt DESC, k.id")
	List<ApiKeyRow> findAllOfProject(UUID projectId);

	@Query("SELECT k FROM ApiKeyRow k WHERE k.id = :keyId AND k.project.id = :projectId")
	Optional<ApiKeyRow> findOfProject(UUID keyId, UUID projectId);

	/**
	 * Whether some live PUBLIC key of an unarchived project that is not being deleted lists the origin. Native because HQL's array_contains
	 * binds the origin as varchar[], and Postgres has no text[] @> varchar[] operator. The containment form is the
	 * one {@code api_keys_allowed_origins_idx} serves.
	 *
	 * @param origin the {@code Origin} header value to look up
	 * @return {@code true} if a live PUBLIC key allows the origin
	 */
	@Query(nativeQuery = true, value = """
		SELECT EXISTS (SELECT 1 FROM api_keys k JOIN projects p ON p.id = k.project_id
			WHERE k.kind = 'PUBLIC' AND k.revoked_at IS NULL AND p.archived_at IS NULL AND p.deletion_requested_at IS NULL
				AND k.allowed_origins @> ARRAY[CAST(:origin AS text)])
		""")
	boolean existsLivePublicKeyForOrigin(String origin);

	/**
	 * Stamps {@code last_used_at} unless another request already did within the interval. The condition lives in the
	 * statement so concurrent requests cannot both write.
	 *
	 * @param keyId      the key to stamp
	 * @param staleBefore only a key last used before this instant (or never) is stamped
	 * @return 1 if stamped, 0 if the key was fresh
	 */
	@Transactional
	@Modifying
	@Query("UPDATE ApiKeyRow k SET k.lastUsedAt = :now WHERE k.id = :keyId AND (k.lastUsedAt IS NULL OR k.lastUsedAt < :staleBefore)")
	int touchLastUsed(UUID keyId, Instant now, Instant staleBefore);
}
