package cc.fascinated.prism.identity.apikey.repository;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.identity.apikey.model.ApiKeyRow;
import cc.fascinated.prism.common.security.HashUtils;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Runs against the real schema, so booting at all proves {@code ddl-auto: validate} accepts the entity mappings
 * (uuid, timestamptz, bytea, text[] and the text+CHECK enum).
 */
class ApiKeyRepositoryTests extends IntegrationTestBase {

	@Autowired
	private ApiKeyRepository apiKeyRepository;

	private ProjectFixtures.ApiKey seedKey(String kind, String[] origins, boolean archived) {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 395, archived);
		return ProjectFixtures.apiKey(jdbcTemplate, projectId, null, kind, false, origins);
	}

	@Test
	void mapsEnumArrayAndTimestampColumns() {
		ProjectFixtures.ApiKey seeded = seedKey("PUBLIC", new String[] {"https://a.example", "https://b.example"}, false);
		ApiKeyRow row = apiKeyRepository.findActiveByKeyHash(HashUtils.sha256(seeded.key())).orElseThrow();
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
		UUID keyId = seedKey("SECRET", new String[0], false).id();
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		assertThat(apiKeyRepository.touchLastUsed(keyId, now, now.minusSeconds(300))).isEqualTo(1);
		assertThat(apiKeyRepository.touchLastUsed(keyId, now.plusSeconds(1), now.minusSeconds(300))).isZero();
		List<java.sql.Timestamp> stored = jdbcTemplate.queryForList(
			"SELECT last_used_at FROM api_keys WHERE id = ?", java.sql.Timestamp.class, keyId);
		assertThat(stored.get(0).toInstant()).isEqualTo(now);
	}
}
