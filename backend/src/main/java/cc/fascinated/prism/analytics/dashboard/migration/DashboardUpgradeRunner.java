package cc.fascinated.prism.analytics.dashboard.migration;

import cc.fascinated.prism.analytics.dashboard.model.DashboardRevisionRow;
import cc.fascinated.prism.analytics.dashboard.model.DashboardRow;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardRepository;
import cc.fascinated.prism.analytics.dashboard.repository.DashboardRevisionRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.ToIntFunction;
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
	 * Upgrades every dashboard and stored revision that is not in the current format. A row that cannot be upgraded
	 * (stored JSON that is not an object, a failing migration step) is logged with its id and left unchanged, so one bad
	 * row never blocks startup; its next run tries it again.
	 *
	 * Revisions are upgraded the same way (without a version bump), so restoring one always yields a current
	 * definition.
	 *
	 * @return how many dashboards and revisions this call upgraded
	 */
	public int upgradeAll() {
		List<DashboardRow> outdatedDashboards = dashboardRepository.findBelowDefinitionVersion(DashboardMigrator.CURRENT_VERSION);
		List<DashboardRevisionRow> outdatedRevisions = revisionRepository
			.findBelowDefinitionVersion(DashboardMigrator.CURRENT_VERSION);
		return upgradeOutdated(new RowKind("dashboard", "dashboards"), outdatedDashboards, DashboardRow::getId,
			DashboardRow::getDefinitionVersion, this::upgradeDashboard)
			+ upgradeOutdated(new RowKind("dashboard revision", "dashboard revisions"), outdatedRevisions,
			DashboardRevisionRow::getId, DashboardRevisionRow::getDefinitionVersion, this::upgradeRevision);
	}

	/**
	 * Upgrades each outdated row in its own transaction and counts the successes. A row whose upgrade throws is logged
	 * and left as it was, so the rest of the batch still runs.
	 *
	 * @param kind the row kind's log wording, singular and plural
	 * @param outdated the rows read below the current definition version
	 * @param idOf reads a row's id for logging
	 * @param definitionVersionOf reads the version a row was stored in, for logging
	 * @param upgradeRow upgrades one row inside the transaction and returns how many rows it changed
	 * @return how many rows were changed
	 * @param <Row> the entity type being upgraded
	 */
	private <Row> int upgradeOutdated(RowKind kind, List<Row> outdated, Function<Row, UUID> idOf,
		ToIntFunction<Row> definitionVersionOf, ToIntFunction<Row> upgradeRow) {
		int upgraded = 0;
		List<UUID> failed = new ArrayList<>();
		for (Row row : outdated) {
			try {
				upgraded += transactionTemplate.execute((status) -> upgradeRow.applyAsInt(row));
			} catch (RuntimeException exception) {
				UUID id = idOf.apply(row);
				failed.add(id);
				LOGGER.error("The {} {} could not be upgraded from definition version {} and was left unchanged",
					kind.singular(), id, definitionVersionOf.applyAsInt(row), exception);
			}
		}
		LOGGER.info("Upgraded {} of {} outdated {} to definition version {}", upgraded, outdated.size(), kind.plural(),
			DashboardMigrator.CURRENT_VERSION);
		if (!failed.isEmpty()) {
			LOGGER.error("{} {} could not be upgraded and are still in an old format: {}", failed.size(), kind.plural(),
				failed);
		}
		return upgraded;
	}

	private int upgradeRevision(DashboardRevisionRow revision) {
		ObjectNode document = (ObjectNode) jsonMapper.readTree(revision.getDefinition());
		migrator.migrate(document, revision.getDefinitionVersion());
		return revisionRepository.migrateDefinition(revision.getId(), revision.getDefinitionVersion(),
			jsonMapper.writeValueAsString(document), DashboardMigrator.CURRENT_VERSION);
	}

	private int upgradeDashboard(DashboardRow dashboard) {
		ObjectNode document = (ObjectNode) jsonMapper.readTree(dashboard.getDefinition());
		migrator.migrate(document, dashboard.getDefinitionVersion());
		return dashboardRepository.migrateDefinition(dashboard.getId(), dashboard.getDefinitionVersion(),
			jsonMapper.writeValueAsString(document), DashboardMigrator.CURRENT_VERSION, clock.instant());
	}

	private record RowKind(String singular, String plural) {
	}
}
