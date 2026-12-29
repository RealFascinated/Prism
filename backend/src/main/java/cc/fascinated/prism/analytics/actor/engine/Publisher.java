package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.document.LiveSessions;
import cc.fascinated.prism.analytics.actor.engine.KindHeads.Replacement;
import cc.fascinated.prism.analytics.actor.tile.TileStore;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Commits heads together with the counts that belong to them, so a reader never sees one without the other.
 */
@Component
public class Publisher {

	private final KindHeads heads;
	private final TileStore tileStore;
	private final LiveSessions liveSessions;
	private final TransactionTemplate transactionTemplate;

	public Publisher(KindHeads heads, TileStore tileStore, LiveSessions liveSessions,
		PlatformTransactionManager transactionManager) {
		this.heads = heads;
		this.tileStore = tileStore;
		this.liveSessions = liveSessions;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	/**
	 * @param owner        the engine that holds the lease
	 * @param publications one commit per kind
	 * @return for each whether its head was still the expected one; nothing is written for the others
	 */
	boolean[] commit(UUID owner, List<Publication> publications) {
		if (publications.isEmpty()) {
			return new boolean[0];
		}
		return transactionTemplate.execute((status) -> {
			boolean[] committed = heads.replace(owner, publications.stream()
				.map((publication) -> new Replacement(publication.before(), publication.after())).toList());
			for (int index = 0; index < committed.length; index++) {
				if (committed[index]) {
					write(publications.get(index));
				}
			}
			return committed;
		});
	}

	/**
	 * Makes a rebuild the published state.
	 *
	 * @param owner         the engine that holds the lease
	 * @param publication   the head of the new build with what was published since it was read
	 * @param rulesRevision the rules it was built with
	 * @return whether the head was still the expected one
	 */
	boolean activate(UUID owner, Publication publication, long rulesRevision) {
		return Boolean.TRUE.equals(transactionTemplate.execute((status) -> {
			boolean activated = heads.activate(owner, new Replacement(publication.before(), publication.after()), rulesRevision);
			if (activated) {
				write(publication);
			}
			return activated;
		}));
	}

	/**
	 * Writes the counts and running sessions of a step towards a build that nobody reads yet.
	 *
	 * @param publication what the step changes
	 */
	void writeUnread(Publication publication) {
		transactionTemplate.executeWithoutResult((status) -> write(publication));
	}

	private void write(Publication publication) {
		KindHead head = publication.after();
		tileStore.apply(head.build(), head.publishedRevision(), publication.counts(), head.floorDay());
		if (!publication.live().isEmpty()) {
			liveSessions.write(head.build(), head.publishedRevision(), publication.live());
		}
	}
}
