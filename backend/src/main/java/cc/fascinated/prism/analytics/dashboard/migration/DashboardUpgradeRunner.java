package cc.fascinated.prism.analytics.dashboard.migration;

import cc.fascinated.prism.analytics.dashboard.model.DashboardRevisionRow;
import cc.fascinated.prism.analytics.dashboard.model.DashboardRow;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardRepository;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardRevisionRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Rewrites every stored dashboard (and its revisions) in an older definition format to {@link DashboardMigrator#CURRENT_VERSION}, one
 * transaction per row. It runs once all beans exist but before the web server starts, so no request ever reads or
 * saves an old document. The update only matches a row still in the version that was read, so running it again, or on
 * several instances at once, changes nothing twice. A row that fails is logged and skipped.
 */
@Component
public class DashboardUpgradeRunner implements SmartInitializingSingleton {

	private static final Logger LOGGER = LoggerFactory.getLogger(DashboardUpgradeRunner.class);

	private final DashboardRepository dashboardRepository;
	private final DashboardRevisionRepository revisionRepository;
	private final DashboardMigrator migrator;
	private final TransactionTemplate transactionTemplate;
	private final JsonMapper jsonMapper;
	private final Clock clock;

	public DashboardUpgradeRunner(DashboardRepository dashboardRepository,
		DashboardRevisionRepository revisionRepository, DashboardMigrator migrator, TransactionTemplate transactionTemplate, JsonMapper jsonMapper, Clock clock) {
		this.dashboardRepository = dashboardRepository;
		this.revisionRepository = revisionRepository;
		this.migrator = migrator;
		this.transactionTemplate = transactionTemplate;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	@Override
	public void afterSingletonsInstantiated() {
		upgradeAll();
	}

	/**
	 * Upgrades every dashboard that is not in the current format. A dashboard that cannot be upgraded (stored JSON that
	 * is not an object, a failing migration step) is logged with its id and left unchanged, so one bad row never
	 * blocks startup; its next run tries it again.
	 *
	 * Stored revisions are upgraded the same way (without a version bump), so restoring one always yields a current
	 * definition.
	 *
	 * @return how many dashboards and revisions this call upgraded
	 */
	public int upgradeAll() {
		return upgradeDashboards() + upgradeRevisions();
	}

	private int upgradeDashboards() {
		List<DashboardRow> outdated = dashboardRepository.findBelowDefinitionVersion(DashboardMigrator.CURRENT_VERSION);
		int upgraded = 0;
		List<UUID> failed = new ArrayList<>();
		for (DashboardRow dashboard : outdated) {
			try {
				Integer changed = transactionTemplate.execute((status) -> upgrade(dashboard));
				upgraded += changed == null ? 0 : changed;
			} catch (RuntimeException exception) {
				failed.add(dashboard.getId());
				LOGGER.error("Dashboard {} could not be upgraded from definition version {} and was left unchanged",
					dashboard.getId(), dashboard.getDefinitionVersion(), exception);
			}
		}
		LOGGER.info("Upgraded {} of {} outdated dashboards to definition version {}", upgraded, outdated.size(),
			DashboardMigrator.CURRENT_VERSION);
		if (!failed.isEmpty()) {
			LOGGER.error("{} dashboards could not be upgraded and are still in an old format: {}", failed.size(), failed);
		}
		return upgraded;
	}

	private int upgradeRevisions() {
		List<DashboardRevisionRow> outdated = revisionRepository
			.findBelowDefinitionVersion(DashboardMigrator.CURRENT_VERSION);
		int upgraded = 0;
		List<UUID> failed = new ArrayList<>();
		for (DashboardRevisionRow revision : outdated) {
			try {
				Integer changed = transactionTemplate.execute((status) -> upgrade(revision));
				upgraded += changed == null ? 0 : changed;
			} catch (RuntimeException exception) {
				failed.add(revision.getId());
				LOGGER.error("Dashboard revision {} could not be upgraded from definition version {} and was left unchanged",
					revision.getId(), revision.getDefinitionVersion(), exception);
			}
		}
		LOGGER.info("Upgraded {} of {} outdated dashboard revisions to definition version {}", upgraded,
			outdated.size(), DashboardMigrator.CURRENT_VERSION);
		if (!failed.isEmpty()) {
			LOGGER.error("{} dashboard revisions could not be upgraded and are still in an old format: {}",
				failed.size(), failed);
		}
		return upgraded;
	}

	private int upgrade(DashboardRevisionRow revision) {
		ObjectNode document = (ObjectNode) jsonMapper.readTree(revision.getDefinition());
		migrator.migrate(document, revision.getDefinitionVersion());
		return revisionRepository.migrateDefinition(revision.getId(), revision.getDefinitionVersion(),
			jsonMapper.writeValueAsString(document), DashboardMigrator.CURRENT_VERSION);
	}

	private int upgrade(DashboardRow dashboard) {
		ObjectNode document = (ObjectNode) jsonMapper.readTree(dashboard.getDefinition());
		migrator.migrate(document, dashboard.getDefinitionVersion());
		return dashboardRepository.migrateDefinition(dashboard.getId(), dashboard.getDefinitionVersion(),
			jsonMapper.writeValueAsString(document), DashboardMigrator.CURRENT_VERSION, clock.instant());
	}
}
