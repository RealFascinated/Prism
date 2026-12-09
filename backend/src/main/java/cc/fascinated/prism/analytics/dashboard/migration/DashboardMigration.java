package cc.fascinated.prism.analytics.dashboard.migration;

import tools.jackson.databind.node.ObjectNode;

/**
 * One step that upgrades a stored dashboard document from {@link #fromVersion()} to the next schema version. Steps are
 * one-way and pure: they only edit the document they are given. {@link DashboardMigrator} runs them in order and sets
 * {@code schema_version} after each one, so a step never touches that field.
 */
public interface DashboardMigration {

	/**
	 * Returns the schema version this step upgrades from; the result is that version plus one.
	 */
	int fromVersion();

	/**
	 * Rewrites the document in place to the shape of the next schema version.
	 *
	 * @param document a document in the shape of {@link #fromVersion()}
	 */
	void apply(ObjectNode document);
}
