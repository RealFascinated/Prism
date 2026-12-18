package cc.fascinated.prism.identity.apikey.repository;

import cc.fascinated.prism.identity.apikey.model.ActiveApiKey;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import jakarta.persistence.EntityManagerFactory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.SessionFactory;

class ActiveApiKeyLookupImpl implements ActiveApiKeyLookup {

	private static final String ACTIVE_KEY = """
		SELECT key.id, project.id AS project_id, key.kind, key.allowed_origins, key.last_used_at,
		       project.retention_days, project.type, project.archived_at IS NOT NULL AS project_archived,
		       (SELECT ingest_paused FROM events_rebuild WHERE id = 1) AS ingest_paused
		FROM api_keys key
		JOIN projects project ON project.id = key.project_id
		WHERE key.key_hash = ? AND key.revoked_at IS NULL AND project.deletion_requested_at IS NULL
		""";

	private final SessionFactory sessions;

	ActiveApiKeyLookupImpl(EntityManagerFactory entityManagerFactory) {
		this.sessions = entityManagerFactory.unwrap(SessionFactory.class);
	}

	/**
	 * Maps the indexed lookup directly on a stateless session so ingest does not set up an ORM query for every key.
	 *
	 * @param keyHash the SHA-256 of the raw API key
	 * @return the live key projection, if present
	 */
	@Override
	public Optional<ActiveApiKey> findActiveByKeyHash(byte[] keyHash) {
		return sessions.fromStatelessSession(session -> session.doReturningWork(connection -> {
			try (var statement = connection.prepareStatement(ACTIVE_KEY)) {
				statement.setBytes(1, keyHash);
				try (var result = statement.executeQuery()) {
					return result.next() ? Optional.of(readKey(result)) : Optional.empty();
				}
			}
		}));
	}

	private static ActiveApiKey readKey(ResultSet result) throws SQLException {
		var origins = result.getArray("allowed_origins");
		try {
			var lastUsed = result.getObject("last_used_at", OffsetDateTime.class);
			return new ActiveApiKey(result.getObject("id", UUID.class), result.getObject("project_id", UUID.class),
				ApiKeyKind.valueOf(result.getString("kind")), List.of((String[]) origins.getArray()),
				lastUsed == null ? null : lastUsed.toInstant(), result.getInt("retention_days"),
				result.getString("type"), result.getBoolean("project_archived"),
				result.getObject("ingest_paused", Boolean.class));
		} finally {
			origins.free();
		}
	}
}
