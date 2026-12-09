package cc.fascinated.prism.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Boots the full application on a random port against real Postgres 19 and ClickHouse 26.8 containers with the real
 * migrations. The containers are shared by every subclass, so the Spring context is cached across test classes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
	"spring.autoconfigure.exclude=org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration"
})
public abstract class IntegrationTestBase {

	@ServiceConnection
	protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestImages.POSTGRES);

	protected static final ClickHouseContainer CLICKHOUSE =
		new ClickHouseContainer(TestImages.CLICKHOUSE);

	static {
		POSTGRES.start();
		CLICKHOUSE.start();
	}

	@DynamicPropertySource
	static void clickHouseProperties(DynamicPropertyRegistry registry) {
		registry.add("prism.clickhouse.url", CLICKHOUSE::getHttpUrl);
		registry.add("prism.clickhouse.user", CLICKHOUSE::getUsername);
		registry.add("prism.clickhouse.password", CLICKHOUSE::getPassword);
		registry.add("prism.clickhouse.database", CLICKHOUSE::getDatabaseName);
	}
}
