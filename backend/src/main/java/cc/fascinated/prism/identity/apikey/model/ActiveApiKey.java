package cc.fascinated.prism.identity.apikey.model;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What authenticating a request needs from a live key and its project, read as one row without loading either entity.
 *
 * @param id the key
 * @param projectId the project the key belongs to
 * @param kind the key kind
 * @param allowedOrigins PUBLIC keys: origins allowed to use the key
 * @param lastUsedAt when the key was last stamped as used, or {@code null} if never
 * @param retentionDays the project's retention
 * @param projectType the project's type slug
 * @param projectArchivedAt when the project was archived, or {@code null} while it is active
 * @param ingestPaused whether ingest is paused instance-wide while the events table is swapped
 */
public record ActiveApiKey(UUID id, UUID projectId, ApiKeyKind kind, List<String> allowedOrigins, Instant lastUsedAt,
	int retentionDays, String projectType, Instant projectArchivedAt, boolean ingestPaused) {
}
