package cc.fascinated.prism.identity.apikey.model;

import java.util.List;
import java.util.UUID;

/**
 * The project an API key authorises requests for.
 *
 * @param keyId          id of the API key
 * @param projectId      project the key belongs to
 * @param kind           key kind
 * @param allowedOrigins PUBLIC keys: origins allowed to use the key
 * @param retentionDays  the project's retention, copied onto every ingested row
 * @param projectType   the project's type slug, which selects the pack that describes its events
 */
public record ApiKeyPrincipal(UUID keyId, UUID projectId, ApiKeyKind kind, List<String> allowedOrigins, int retentionDays,
	String projectType) {

	public boolean isPublic() {
		return kind == ApiKeyKind.PUBLIC;
	}
}
