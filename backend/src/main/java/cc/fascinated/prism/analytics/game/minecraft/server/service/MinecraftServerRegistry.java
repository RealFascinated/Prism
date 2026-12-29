package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.ServerIngestState;
import cc.fascinated.prism.analytics.game.minecraft.server.repository.MinecraftServerRepository;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import cc.fascinated.prism.common.validation.UuidFormats;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * The registry of Minecraft servers that the pack's {@code server} managed key names: a value is registered when it is the
 * ID of an active server of the project. A deleted server is refused with its own code, so the plugin can stop sending.
 */
@Service
public class MinecraftServerRegistry implements ManagedKeyRegistry {

	/** The registry ID the Minecraft pack names in its managed keys. */
	public static final String ID = "minecraft_servers";

	private final MinecraftServerRepository serverRepository;

	public MinecraftServerRegistry(MinecraftServerRepository serverRepository) {
		this.serverRepository = serverRepository;
	}

	@Override
	public String id() {
		return ID;
	}

	/**
	 * Refuses every value that is not a UUIDv7 or does not name an active server of the project. Archived servers are
	 * refused so their history cannot grow, and deleting or deleted servers are refused with {@link
	 * RejectionCode#SERVER_DELETED} so no data reaches a server that is being or has been erased.
	 *
	 * @param projectId the project the batch was sent to
	 * @param values the distinct values to check
	 * @return the refusal code of each refused value, keyed by the value
	 */
	@Override
	public Map<String, RejectionCode> refusals(UUID projectId, Collection<String> values) {
		Map<String, RejectionCode> refusals = new HashMap<>();
		Map<UUID, String> valuesById = new HashMap<>();
		for (String value : values) {
			if (UuidFormats.isV7(value)) {
				valuesById.put(UUID.fromString(value), value);
			} else {
				refusals.put(value, RejectionCode.UNREGISTERED_MANAGED_VALUE);
			}
		}
		if (valuesById.isEmpty()) {
			return refusals;
		}
		Map<UUID, ServerIngestState> servers = new HashMap<>();
		for (ServerIngestState server : serverRepository.findIngestStates(projectId, valuesById.keySet())) {
			servers.put(server.id(), server);
		}
		valuesById.forEach((id, value) -> {
			ServerIngestState server = servers.get(id);
			if (server == null) {
				refusals.put(value, RejectionCode.UNREGISTERED_MANAGED_VALUE);
			} else if (server.deletionState() != MinecraftServerDeletionState.ACTIVE) {
				refusals.put(value, RejectionCode.SERVER_DELETED);
			} else if (server.archived()) {
				refusals.put(value, RejectionCode.UNREGISTERED_MANAGED_VALUE);
			}
		});
		return refusals;
	}
}
