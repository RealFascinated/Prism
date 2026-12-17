package cc.fascinated.prism.analytics.game.minecraft.server.service;

import cc.fascinated.prism.analytics.game.minecraft.server.repository.MinecraftServerRepository;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.common.validation.UuidFormats;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The registry of Minecraft servers that the pack's {@code server} managed key names: a value is registered when it is the
 * ID of an active server of the project.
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
	 * refused so their history cannot grow.
	 *
	 * @param projectId the project the batch was sent to
	 * @param values the distinct values to check
	 * @return the values that are not active servers of the project
	 */
	@Override
	@Transactional(readOnly = true)
	public Set<String> unknownOrArchived(UUID projectId, Collection<String> values) {
		Set<String> unknown = new HashSet<>();
		Map<UUID, String> valuesById = new HashMap<>();
		for (String value : values) {
			if (UuidFormats.isV7(value)) {
				valuesById.put(UUID.fromString(value), value);
			} else {
				unknown.add(value);
			}
		}
		if (valuesById.isEmpty()) {
			return unknown;
		}
		Set<UUID> active = new HashSet<>(serverRepository.findActiveIds(projectId, valuesById.keySet()));
		valuesById.forEach((id, value) -> {
			if (!active.contains(id)) {
				unknown.add(value);
			}
		});
		return unknown;
	}
}
