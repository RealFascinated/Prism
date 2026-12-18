package cc.fascinated.prism.analytics.metrics.repository;

import cc.fascinated.prism.analytics.metrics.model.MetricKindId;
import cc.fascinated.prism.analytics.metrics.model.MetricKindRow;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and writes {@code metric_kinds}. Every statement is scoped by project.
 */
public interface MetricKindRepository extends JpaRepository<MetricKindRow, MetricKindId> {

	/**
	 * Lists the registered kinds of some metrics.
	 *
	 * @param projectId the project
	 * @param metrics   the metric names
	 * @return a row per registered metric
	 */
	@Query("SELECT k FROM MetricKindRow k WHERE k.id.projectId = :projectId AND k.id.metric IN :metrics")
	List<MetricKindRow> findAllOf(@Param("projectId") UUID projectId, @Param("metrics") Collection<String> metrics);

	/**
	 * Registers the kind of a metric unless it is registered already, so the first writer fixes the kind. A project that
	 * no longer exists is skipped.
	 *
	 * @param projectId the project
	 * @param metric    the metric name
	 * @param kind      the kind's wire name
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO metric_kinds (project_id, metric, kind)
		SELECT p.id, :metric, :kind FROM projects p WHERE p.id = :projectId
		ON CONFLICT (project_id, metric) DO NOTHING""")
	void establish(@Param("projectId") UUID projectId, @Param("metric") String metric, @Param("kind") String kind);

	/**
	 * Removes the registration of metrics, so they can be reported again as another kind.
	 *
	 * @param projectId the project
	 * @param metrics   the metric names
	 */
	@Transactional
	@Modifying
	@Query("DELETE FROM MetricKindRow k WHERE k.id.projectId = :projectId AND k.id.metric IN :metrics")
	void forget(@Param("projectId") UUID projectId, @Param("metrics") Collection<String> metrics);
}
