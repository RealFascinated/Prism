package cc.fascinated.prism.analytics.game.minecraft.domain.repository;

import java.sql.PreparedStatement;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

class ListedHostLookupImpl implements ListedHostLookup {

	private final JdbcTemplate jdbcTemplate;

	ListedHostLookupImpl(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public List<String> findListedHosts(UUID projectId, Collection<String> hosts) {
		return jdbcTemplate.query((connection) -> {
			PreparedStatement statement = connection.prepareStatement("SELECT host FROM minecraft_domains "
				+ "WHERE project_id = ? AND host = ANY (?)");
			statement.setObject(1, projectId);
			statement.setArray(2, connection.createArrayOf("text", hosts.toArray()));
			return statement;
		}, (row, index) -> row.getString(1));
	}
}
