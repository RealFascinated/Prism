package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.engine.KindHead.KindKey;
import cc.fascinated.prism.analytics.actor.engine.KindHeads.StoredRules;
import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.analytics.actor.service.session.topology.SessionTopologies;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * The plans of the kinds the engine follows, read once per revision of their rules. Only the engine's own thread uses
 * the kept plans.
 */
@Component
public class KindPlans {

	private final KindHeads heads;
	private final ActorKindService actorKindService;
	private final PackRegistry packRegistry;
	private final SessionTopologies topologies;
	private final Map<KindKey, Published> published = new HashMap<>();

	/**
	 * Creates the plans.
	 *
	 * @param heads reads the stored rules
	 * @param actorKindService understands stored rules
	 * @param packRegistry resolves the pack of a project
	 * @param topologies resolves how the streams of a kind combine
	 */
	public KindPlans(KindHeads heads, ActorKindService actorKindService, PackRegistry packRegistry,
		SessionTopologies topologies) {
		this.heads = heads;
		this.actorKindService = actorKindService;
		this.packRegistry = packRegistry;
		this.topologies = topologies;
	}

	private record Published(long rulesRevision, KindPlan plan) {
	}

	/**
	 * Finds the plan of the rules a kind was built with.
	 *
	 * @param head the kind
	 * @return the plan
	 */
	KindPlan published(KindHead head) {
		Published kept = published.get(head.key());
		if (kept == null || kept.rulesRevision != head.rulesRevision()) {
			StoredRules rules = heads.rules(head.key());
			kept = new Published(head.rulesRevision(), plan(head, rules.published()));
			published.put(head.key(), kept);
		}
		return kept.plan;
	}

	/**
	 * Makes the plan of any rules of a kind.
	 *
	 * @param head the kind
	 * @param rulesJson the rules as stored
	 * @return the plan
	 */
	KindPlan plan(KindHead head, String rulesJson) {
		return KindPlan.of(actorKindService.readRules(rulesJson), packRegistry.require(head.projectType()), topologies);
	}

	void keepOnly(Set<KindKey> keys) {
		published.keySet().retainAll(keys);
	}
}
