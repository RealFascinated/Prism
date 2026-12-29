package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.analytics.actor.document.ActorDocument;
import cc.fascinated.prism.analytics.actor.document.DocumentRows.Target;
import cc.fascinated.prism.analytics.actor.document.DocumentRows;
import cc.fascinated.prism.analytics.actor.document.DocumentStore;

/**
 * The changed documents of one tick, written in as few inserts as their size allows.
 */
final class RecentRows {

	private static final int MOST_BYTES = 16 * 1024 * 1024;

	private final DocumentStore documentStore;
	private DocumentRows rows = new DocumentRows();
	private long added;

	RecentRows(DocumentStore documentStore) {
		this.documentStore = documentStore;
	}

	void add(Target target, ActorDocument before, ActorDocument after) {
		int countBefore = rows.count();
		rows.add(target, before, after);
		added += rows.count() - countBefore;
		if (rows.bytes() >= MOST_BYTES) {
			flush();
		}
	}

	/**
	 * @return how many rows were added, written or not
	 */
	long added() {
		return added;
	}

	void flush() {
		documentStore.insertRecent(rows);
		rows = new DocumentRows();
	}
}
