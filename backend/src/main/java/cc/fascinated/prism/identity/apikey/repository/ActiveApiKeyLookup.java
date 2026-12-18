package cc.fascinated.prism.identity.apikey.repository;

import cc.fascinated.prism.identity.apikey.model.ActiveApiKey;
import java.util.Optional;

interface ActiveApiKeyLookup {

	/**
	 * Reads the live key and the request gates in one statement, without loading entities.
	 *
	 * @param keyHash the SHA-256 of the raw API key
	 * @return the key and its project, or empty if the key is unknown or revoked
	 */
	Optional<ActiveApiKey> findActiveByKeyHash(byte[] keyHash);
}
