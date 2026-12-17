package cc.fascinated.prism.analytics.catalog.service;

import cc.fascinated.prism.analytics.catalog.repository.ServerRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Resolves the names a proxy uses for its backends to registered servers.
 */
@Service
public class ServerService {

	private final ServerRepository serverRepository;

	public ServerService(ServerRepository serverRepository) {
		this.serverRepository = serverRepository;
	}

	/**
	 * Resolves a proxy backend name to the registered server it belongs to. An ambiguous name, one shared by two servers
	 * of the project, resolves to nothing rather than to a guess, so the name stays unattributed.
	 *
	 * @param projectId the project the event was sent to
	 * @param backendName the backend name from the proxy event
	 * @return the server ID, or empty when no server or more than one server is linked to the name
	 */
	public Optional<UUID> resolveProxyBackend(UUID projectId, String backendName) {
		List<UUID> serverIds = serverRepository.findIdsByProxyBackend(projectId, backendName);
		return serverIds.size() == 1 ? Optional.of(serverIds.getFirst()) : Optional.empty();
	}
}
