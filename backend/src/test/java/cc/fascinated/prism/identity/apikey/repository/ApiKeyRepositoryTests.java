package cc.fascinated.prism.identity.apikey.repository;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.identity.apikey.model.ApiKeyRow;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Runs against the real schema, so booting at all proves {@code ddl-auto: validate} accepts the entity mappings
 * (uuid, timestamptz, bytea, text[] and the text+CHECK enum).
 */
class ApiKeyRepositoryTests extends IntegrationTestBase {

	@Autowired
	private ApiKeyRepository apiKeyRepository;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	private UUID seedKey(String kind, String[] origins, boolean archived) {
		UUID orgId = UUID.randomUUID();
		UUID projectId = UUID.randomUUID();
		UUID keyId = UUID.randomUUID();
		jdbcTemplate.update("INSERT INTO orgs (id, slug, name) VALUES (?, ?, 'Org')", orgId, "org-" + orgId);
		jdbcTemplate.update("INSERT INTO projects (id, org_id, slug, name, archived_at) VALUES (?, ?, 'p', 'P', ?)",
			projectId, orgId, archived ? java.sql.Timestamp.from(Instant.now()) : null);
		jdbcTemplate.update("INSERT INTO api_keys (id, project_id, name, kind, key_prefix, key_hash, allowed_origins) "
			+ "VALUES (?, ?, 'k', ?, 'prism_', ?, ?)", keyId, projectId, kind, HashUtils.sha256(keyId.toString()), origins);
		return keyId;
	}

	@Test
	void mapsEnumArrayAndTimestampColumns() {
		UUID keyId = seedKey("PUBLIC", new String[] {"https://a.example", "https://b.example"}, false);
		ApiKeyRow row = apiKeyRepository.findActiveByKeyHash(HashUtils.sha256(keyId.toString())).orElseThrow();
		assertThat(row.getKind()).isEqualTo(ApiKeyKind.PUBLIC);
		assertThat(row.getAllowedOrigins()).containsExactly("https://a.example", "https://b.example");
		assertThat(row.getCreatedAt()).isNotNull();
		assertThat(row.getProject().getRetentionDays()).isEqualTo(395);
	}

	@Test
	void matchesOriginsInsideTheArrayOfLivePublicKeysOnly() {
		seedKey("PUBLIC", new String[] {"https://live.example"}, false);
		seedKey("PUBLIC", new String[] {"https://archived.example"}, true);
		assertThat(apiKeyRepository.existsLivePublicKeyForOrigin("https://live.example")).isTrue();
		assertThat(apiKeyRepository.existsLivePublicKeyForOrigin("https://archived.example")).isFalse();
		assertThat(apiKeyRepository.existsLivePublicKeyForOrigin("https://unknown.example")).isFalse();
	}

	@Test
	void touchLastUsedWritesOnlyWhenStale() {
		UUID keyId = seedKey("SECRET", new String[0], false);
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		assertThat(apiKeyRepository.touchLastUsed(keyId, now, now.minusSeconds(300))).isEqualTo(1);
		assertThat(apiKeyRepository.touchLastUsed(keyId, now.plusSeconds(1), now.minusSeconds(300))).isZero();
		List<java.sql.Timestamp> stored = jdbcTemplate.queryForList(
			"SELECT last_used_at FROM api_keys WHERE id = ?", java.sql.Timestamp.class, keyId);
		assertThat(stored.get(0).toInstant()).isEqualTo(now);
	}
}
