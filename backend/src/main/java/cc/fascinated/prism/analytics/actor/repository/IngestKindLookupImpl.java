package cc.fascinated.prism.analytics.actor.repository;

import cc.fascinated.prism.analytics.actor.model.ActorKindRules;
import java.sql.PreparedStatement;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

class IngestKindLookupImpl implements IngestKindLookup {

	private final JdbcTemplate jdbcTemplate;

	IngestKindLookupImpl(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public List<ActorKindRules> findRulesOfKindsOrFenced(UUID projectId, Collection<String> kinds) {
		return jdbcTemplate.query((connection) -> {
			PreparedStatement statement = connection.prepareStatement("SELECT kind, rules, fenced FROM actor_kinds "
				+ "WHERE project_id = ? AND (fenced OR kind = ANY (?))");
			statement.setObject(1, projectId);
			statement.setArray(2, connection.createArrayOf("text", kinds.toArray()));
			return statement;
		}, (row, index) -> new ActorKindRules(row.getString(1), row.getString(2), row.getBoolean(3)));
	}
}
