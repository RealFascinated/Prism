package cc.fascinated.prism.platform.monitoring.collector;

import java.util.function.Consumer;

/**
 * State that moves forward as observations are collected but only becomes final once the batch that holds them was
 * stored. {@link #stage} advances the working value so the next collection starts after it, and returns the action that
 * makes it the committed value; {@link #rollback} puts the working value back to the committed one when staged batches
 * are given up.
 *
 * @param <T> the type of the state, for example a counter baseline or a time cursor
 */
final class StagedValue<T> {

	private T committed;
	private T staged;

	StagedValue(T initial) {
		this.committed = initial;
		this.staged = initial;
	}

	/**
	 * Returns what the next collection must start from.
	 */
	synchronized T staged() {
		return staged;
	}

	/**
	 * Advances the working value.
	 *
	 * @param next the state after this collection
	 * @param commits receives the action that commits {@code next}; run it once the batch was stored, in batch order
	 */
	synchronized void stage(T next, Consumer<Runnable> commits) {
		staged = next;
		commits.accept(() -> commit(next));
	}

	/**
	 * Returns the working value to the last committed one.
	 */
	synchronized void rollback() {
		staged = committed;
	}

	private synchronized void commit(T value) {
		committed = value;
	}
}
