package cc.fascinated.prism.analytics.game.minecraft.domain.service;

import cc.fascinated.prism.analytics.game.minecraft.domain.repository.MinecraftDomainRepository;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The registry of join domains that the Minecraft pack's {@code join_host} managed key names. Only a host the project
 * lists is recorded on a join; any other host is dropped from the event, and the join itself is still stored and counted.
 */
@Service
public class MinecraftJoinDomainRegistry implements ManagedKeyRegistry {

	/** The registry ID the Minecraft pack names in its managed keys. */
	public static final String ID = "minecraft_join_domains";

	private final MinecraftDomainRepository domainRepository;

	public MinecraftJoinDomainRegistry(MinecraftDomainRepository domainRepository) {
		this.domainRepository = domainRepository;
	}

	@Override
	public String id() {
		return ID;
	}

	/**
	 * Refuses every host the project does not list, with one lookup for the whole batch.
	 *
	 * @param projectId the project the batch was sent to
	 * @param values the distinct normalised hosts to check
	 * @return {@link RejectionCode#UNREGISTERED_MANAGED_VALUE} for each unlisted host, keyed by the host
	 */
	@Override
	@Transactional(readOnly = true)
	public Map<String, RejectionCode> refusals(UUID projectId, Collection<String> values) {
		Set<String> listed = new HashSet<>(domainRepository.findListedHosts(projectId, values));
		Map<String, RejectionCode> refusals = new HashMap<>();
		for (String value : values) {
			if (!listed.contains(value)) {
				refusals.put(value, RejectionCode.UNREGISTERED_MANAGED_VALUE);
			}
		}
		return refusals;
	}

	@Override
	public boolean dropsUnregistered() {
		return true;
	}
}
