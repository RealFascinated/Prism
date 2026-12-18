package cc.fascinated.prism.tenancy.project.repository;

import cc.fascinated.prism.identity.user.UserRole;
import cc.fascinated.prism.tenancy.org.model.OrgRole;
import cc.fascinated.prism.tenancy.project.dto.ProjectAccessLookup;
import cc.fascinated.prism.tenancy.project.model.ProjectRole;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;

@Component
class ProjectAccessLookupQueryImpl implements ProjectAccessLookupQuery {

	private static final String ACCESS_LOOKUP = """
		SELECT p.id, p.org_id, p.slug, p.name, p.type, p.retention_days, p.created_at, p.archived_at, p.icon_updated_at,
		       om.role AS org_role, pm.role AS project_role, o.system AS system_org, u.role AS user_role
		FROM projects p
		JOIN orgs o ON o.id = p.org_id AND o.deletion_requested_at IS NULL
		LEFT JOIN org_members om ON om.org_id = p.org_id AND om.user_id = ?
		LEFT JOIN project_members pm ON pm.project_id = p.id AND pm.user_id = ?
		LEFT JOIN users u ON u.id = ?
		WHERE p.id = ? AND p.deletion_requested_at IS NULL
		""";

	private final DataSource dataSource;

	ProjectAccessLookupQueryImpl(DataSource dataSource) {
		this.dataSource = dataSource;
	}

	/**
	 * Runs the single indexed access statement on the connection of an active transaction if there is one, otherwise on
	 * a borrowed connection in autocommit mode. Going straight to the data source, instead of through the JPA
	 * repository proxy, avoids a Hibernate session, query plan lookup, transaction interceptor and entity hydration on
	 * every request.
	 *
	 * @param projectId the project
	 * @param userId the caller
	 * @return the lookup row, empty when the project is missing or hidden
	 */
	@Override
	public Optional<ProjectAccessLookup> findAccessLookup(UUID projectId, UUID userId) {
		var connection = DataSourceUtils.getConnection(dataSource);
		try (var statement = connection.prepareStatement(ACCESS_LOOKUP)) {
			statement.setObject(1, userId);
			statement.setObject(2, userId);
			statement.setObject(3, userId);
			statement.setObject(4, projectId);
			try (var result = statement.executeQuery()) {
				return result.next() ? Optional.of(readLookup(result)) : Optional.empty();
			}
		} catch (SQLException exception) {
			throw new IllegalStateException("Failed to read project access", exception);
		} finally {
			DataSourceUtils.releaseConnection(connection, dataSource);
		}
	}

	private static ProjectAccessLookup readLookup(ResultSet result) throws SQLException {
		return new ProjectAccessLookup(
			result.getObject("id", UUID.class),
			result.getObject("org_id", UUID.class),
			result.getString("slug"),
			result.getString("name"),
			result.getString("type"),
			result.getInt("retention_days"),
			instant(result.getObject("created_at", OffsetDateTime.class)),
			instant(result.getObject("archived_at", OffsetDateTime.class)),
			instant(result.getObject("icon_updated_at", OffsetDateTime.class)),
			enumValue(result.getString("org_role"), OrgRole::valueOf),
			enumValue(result.getString("project_role"), ProjectRole::valueOf),
			result.getBoolean("system_org"),
			enumValue(result.getString("user_role"), UserRole::valueOf));
	}

	private static Instant instant(OffsetDateTime value) {
		return value == null ? null : value.toInstant();
	}

	private static <T> T enumValue(String value, Function<String, T> valueOf) {
		return value == null ? null : valueOf.apply(value);
	}
}
