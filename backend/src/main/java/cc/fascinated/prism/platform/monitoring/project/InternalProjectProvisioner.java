package cc.fascinated.prism.platform.monitoring.project;

import cc.fascinated.prism.analytics.actor.service.ActorKindService;
import cc.fascinated.prism.platform.monitoring.MonitoringProperties;
import cc.fascinated.prism.tenancy.org.repository.OrgRepository;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Creates what Prism's self-monitoring needs, at startup and only when it is missing: the instance-owned org and the
 * project inside it. The metrics dashboard is not stored; it is defined in code, see
 * {@link cc.fascinated.prism.analytics.dashboard.builtin.BuiltinDashboards}.
 * <p>
 * Safe to run on several instances at once: every insert is a no-op when the row exists. The org has no members, so
 * only instance admins reach the project, see {@link cc.fascinated.prism.identity.access.service.AccessService}.
 */
@Component
@ConditionalOnProperty(prefix = "prism.metrics.internal", name = "enabled", havingValue = "true", matchIfMissing = true)
public class InternalProjectProvisioner implements SmartInitializingSingleton {

	private final OrgRepository orgRepository;
	private final ProjectRepository projectRepository;
	private final MonitoringProperties properties;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;
	private final ActorKindService actorKindService;

	public InternalProjectProvisioner(OrgRepository orgRepository, ProjectRepository projectRepository,
		MonitoringProperties properties, TransactionTemplate transactionTemplate, Clock clock,
		ActorKindService actorKindService) {
		this.orgRepository = orgRepository;
		this.projectRepository = projectRepository;
		this.properties = properties;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
		this.actorKindService = actorKindService;
	}

	@Override
	public void afterSingletonsInstantiated() {
		provision();
	}

	/**
	 * Creates the org and the project that are missing.
	 *
	 * @return the internal project
	 * @throws IllegalStateException when the reserved org slug belongs to an ordinary org
	 */
	public ProjectRow provision() {
		Instant now = clock.instant();
		transactionTemplate.executeWithoutResult((status) -> {
			orgRepository.insertSystemOrgIfAbsent(InternalProjects.ORG_SLUG, InternalProjects.ORG_NAME, now);
			UUID orgId = orgRepository.findSystemOrgId().orElseThrow(() -> new IllegalStateException(
				"The org slug " + InternalProjects.ORG_SLUG + " is taken by an ordinary org; rename that org"));
			projectRepository.insertIfAbsent(orgId, InternalProjects.PROJECT_SLUG, InternalProjects.PROJECT_NAME,
				properties.internal().retentionDays(), now);
			actorKindService.ensureGeneric(projectRepository.findSystemProject().orElseThrow().getId());
		});
		return projectRepository.findSystemProject().orElseThrow();
	}
}
