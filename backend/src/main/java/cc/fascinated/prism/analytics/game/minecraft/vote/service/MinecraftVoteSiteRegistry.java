package cc.fascinated.prism.analytics.game.minecraft.vote.service;

import cc.fascinated.prism.analytics.game.minecraft.vote.model.MinecraftVoteSiteRow;
import cc.fascinated.prism.analytics.game.minecraft.vote.repository.MinecraftVoteSiteRepository;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The registry of vote sites that the Minecraft pack's {@code site} managed key names. A vote is accepted only from a site
 * the project has enabled and given a reporter, and only from that reporter (see {@link #ownersOf}).
 */
@Service
public class MinecraftVoteSiteRegistry implements ManagedKeyRegistry {

	/** The registry ID the Minecraft pack names in its managed keys. */
	public static final String ID = "minecraft_vote_sites";

	private final MinecraftVoteSiteRepository siteRepository;

	public MinecraftVoteSiteRegistry(MinecraftVoteSiteRepository siteRepository) {
		this.siteRepository = siteRepository;
	}

	@Override
	public String id() {
		return ID;
	}

	/**
	 * Refuses every site that is not configured, is disabled or has no reporter, with one lookup for the whole batch.
	 *
	 * @param projectId the project the batch was sent to
	 * @param values the distinct site names to check
	 * @return {@link RejectionCode#UNREGISTERED_MANAGED_VALUE} for each refused site, keyed by the site name
	 */
	@Override
	@Transactional(readOnly = true)
	public Map<String, RejectionCode> refusals(UUID projectId, Collection<String> values) {
		Map<String, UUID> reporters = reportersOf(projectId, values);
		Map<String, RejectionCode> refusals = new HashMap<>();
		for (String value : values) {
			if (!reporters.containsKey(value)) {
				refusals.put(value, RejectionCode.UNREGISTERED_MANAGED_VALUE);
			}
		}
		return refusals;
	}

	/**
	 * Returns the reporter of each accepting site, the only server whose votes the site may carry.
	 *
	 * @param projectId the project the batch was sent to
	 * @param values the distinct site names to look up
	 * @return the reporter ID of each enabled site that has one, keyed by the site name
	 */
	@Override
	@Transactional(readOnly = true)
	public Map<String, UUID> ownersOf(UUID projectId, Collection<String> values) {
		return reportersOf(projectId, values);
	}

	/**
	 * Finds the reporter of each site that accepts votes.
	 *
	 * @param projectId the project
	 * @param values the site names to look up
	 * @return the reporter of each enabled site that has one, keyed by the site name
	 */
	private Map<String, UUID> reportersOf(UUID projectId, Collection<String> values) {
		Map<String, UUID> reporters = new HashMap<>();
		for (MinecraftVoteSiteRow site : siteRepository.findBySites(projectId, values)) {
			if (site.isEnabled() && site.getReporterId() != null) {
				reporters.put(site.getSite(), site.getReporterId());
			}
		}
		return reporters;
	}
}
