package cc.fascinated.prism.analytics.game.minecraft.vote.service;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import cc.fascinated.prism.analytics.game.minecraft.server.repository.MinecraftServerRepository;
import cc.fascinated.prism.analytics.game.minecraft.vote.model.MinecraftVoteSiteRow;
import cc.fascinated.prism.analytics.game.minecraft.vote.repository.MinecraftVoteSiteRepository;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.ingest.validation.RejectionCode;
import cc.fascinated.prism.common.validation.UuidFormats;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The registry of vote sites that the Minecraft pack's {@code site} managed key names. A vote for a missing site adds
 * it with the site name as its label, enabled and reported by the voting server. A vote is accepted only from a site
 * the project has enabled and given a reporter, and only from that reporter (see {@link #ownersOf}); a removed site is
 * not added again by votes.
 */
@Service
public class MinecraftVoteSiteRegistry implements ManagedKeyRegistry {

	/** The registry ID the Minecraft pack names in its managed keys. */
	public static final String ID = "minecraft_vote_sites";

	private final MinecraftVoteSiteRepository siteRepository;
	private final MinecraftServerRepository serverRepository;
	private final Clock clock;

	public MinecraftVoteSiteRegistry(MinecraftVoteSiteRepository siteRepository, MinecraftServerRepository serverRepository,
		Clock clock) {
		this.siteRepository = siteRepository;
		this.serverRepository = serverRepository;
		this.clock = clock;
	}

	@Override
	public String id() {
		return ID;
	}

	/**
	 * Adds each valid missing site the batch names, with its site name as the default label and the named active server
	 * as its reporter. Removed sites keep their tombstone, existing sites are left untouched, and the unique key makes
	 * concurrent votes for the same site store one row.
	 *
	 * @param projectId the project the batch was sent to
	 * @param owners the server the batch named for each site, or {@code null} when it named none, keyed by site
	 */
	@Override
	@Transactional
	public void registerMissing(UUID projectId, Map<String, String> owners) {
		Map<String, UUID> reportersBySite = new LinkedHashMap<>();
		Set<UUID> serverIds = new HashSet<>();
		for (Map.Entry<String, String> entry : owners.entrySet()) {
			String site = entry.getKey();
			String owner = entry.getValue();
			if (!MinecraftVoteSiteService.isValidSiteName(site) || owner == null || !UuidFormats.isV7(owner)) {
				continue;
			}
			UUID reporterId = UUID.fromString(owner);
			reportersBySite.put(site, reporterId);
			serverIds.add(reporterId);
		}
		if (reportersBySite.isEmpty()) {
			return;
		}
		Set<UUID> activeServers = new HashSet<>();
		for (MinecraftServerRow server : serverRepository.findIngestStates(projectId, serverIds)) {
			if (server.getDeletionState() == MinecraftServerDeletionState.ACTIVE && server.getArchivedAt() == null) {
				activeServers.add(server.getId().id());
			}
		}
		Map<String, UUID> eligible = new LinkedHashMap<>();
		for (Map.Entry<String, UUID> entry : reportersBySite.entrySet()) {
			if (activeServers.contains(entry.getValue())) {
				eligible.put(entry.getKey(), entry.getValue());
			}
		}
		if (eligible.isEmpty()) {
			return;
		}
		Set<String> existing = new HashSet<>();
		for (MinecraftVoteSiteRow row : siteRepository.findBySites(projectId, eligible.keySet())) {
			existing.add(row.getSite());
		}
		Instant now = clock.instant();
		for (Map.Entry<String, UUID> entry : eligible.entrySet()) {
			if (!existing.contains(entry.getKey())) {
				siteRepository.registerFromVote(projectId, entry.getKey(), entry.getKey(), entry.getValue(), now);
			}
		}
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
