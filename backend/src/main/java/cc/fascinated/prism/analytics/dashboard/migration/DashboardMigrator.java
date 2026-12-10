package cc.fascinated.prism.analytics.dashboard.migration;

import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.node.ObjectNode;

/**
 * Upgrades stored dashboard documents to {@link #CURRENT_VERSION} by running every {@link DashboardMigration} from the
 * document's version upwards. Changing the shape of the definition means raising {@link #CURRENT_VERSION}, the
 * {@code schema_version} constant in {@code dashboard/definition.schema.json} and adding the step that converts the
 * previous shape. Construction fails when a step is missing, so a gap shows up at startup.
 */
@Component
public class DashboardMigrator {

	public static final int CURRENT_VERSION = 11;

	private final List<DashboardMigration> steps;

	public DashboardMigrator(List<DashboardMigration> steps) {
		this.steps = steps.stream().sorted(Comparator.comparingInt(DashboardMigration::fromVersion)).toList();
		for (int index = 0; index < this.steps.size(); index++) {
			if (this.steps.get(index).fromVersion() != index + 1) {
				throw new IllegalStateException("Dashboard migrations must cover versions 1.." + (CURRENT_VERSION - 1)
					+ " once each; found a step from version " + this.steps.get(index).fromVersion() + " at position "
					+ (index + 1));
			}
		}
		if (this.steps.size() != CURRENT_VERSION - 1) {
			throw new IllegalStateException("Dashboard schema version is " + CURRENT_VERSION + " but there are "
				+ this.steps.size() + " migration steps, expected " + (CURRENT_VERSION - 1));
		}
	}

	/**
	 * Upgrades a document to the current version in place, setting {@code schema_version} after each step.
	 *
	 * @param document the stored document
	 * @param fromVersion the version the document is in
	 * @throws IllegalArgumentException when {@code fromVersion} is not a known older version
	 */
	public void migrate(ObjectNode document, int fromVersion) {
		if (fromVersion < 1 || fromVersion > CURRENT_VERSION) {
			throw new IllegalArgumentException("Unknown dashboard schema version " + fromVersion);
		}
		for (DashboardMigration step : steps.subList(fromVersion - 1, steps.size())) {
			step.apply(document);
			document.put("schema_version", step.fromVersion() + 1);
		}
	}
}
