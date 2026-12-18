package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.clickhouse.write.SynchronousClickHouseInserterConfiguration;
import java.net.URI;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * Boots the full application on a random port against real Postgres, ClickHouse, Dragonfly, RustFS (S3) and Mailpit
 * containers with the real migrations. The containers are shared by every subclass, so the Spring context is cached
 * across test classes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(SynchronousClickHouseInserterConfiguration.class)
public abstract class IntegrationTestBase {

	@LocalServerPort
	protected int port;
	@Autowired
	protected JdbcTemplate jdbcTemplate;
	@Autowired
	protected PasswordEncoder passwordEncoder;

	private AccountFixtures accounts;

	@ServiceConnection
	protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestImages.POSTGRES);

	protected static final ClickHouseContainer CLICKHOUSE = SharedClickHouse.plainUnstarted();

	protected static final GenericContainer<?> DRAGONFLY = new GenericContainer<>(TestImages.DRAGONFLY)
		.withExposedPorts(6379).withCommand("dragonfly", "--requirepass=prism")
		.waitingFor(Wait.forListeningPort());

	protected static final String S3_BUCKET = "prism-test";
	private static final String S3_ACCESS_KEY = "prism-test";
	private static final String S3_SECRET_KEY = "prism-test-secret";

	protected static final GenericContainer<?> S3 = new GenericContainer<>(TestImages.S3)
		.withExposedPorts(9000).withEnv("RUSTFS_ACCESS_KEY", S3_ACCESS_KEY).withEnv("RUSTFS_SECRET_KEY", S3_SECRET_KEY)
		.waitingFor(Wait.forHttp("/health").forPort(9000));

	/** Accepts only {@code @example.com} recipients, so a test can make a send fail by using another domain. */
	protected static final GenericContainer<?> MAILPIT = new GenericContainer<>(TestImages.MAILPIT)
		.withExposedPorts(1025, 8025).withEnv("MP_SMTP_ALLOWED_RECIPIENTS", "@example\\.com$")
		.waitingFor(Wait.forHttp("/readyz").forPort(8025));

	static {
		Startables.deepStart(MAILPIT, S3, POSTGRES, CLICKHOUSE, DRAGONFLY).join();
		createBucket();
	}

	/**
	 * The account fixtures for this test instance, created on first use. Each test method gets a fresh instance, so
	 * this is built once per test.
	 *
	 * @return the account fixtures bound to this test's port and database
	 */
	protected AccountFixtures accounts() {
		if (accounts == null) {
			accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		}
		return accounts;
	}

	/**
	 * A client with no session, primed with the setup status request the CSRF cookie comes from; without it every
	 * state-changing request fails with {@code csrf_invalid}.
	 *
	 * @return a new anonymous client
	 */
	protected BrowserClient anonymous() throws Exception {
		BrowserClient client = new BrowserClient(port);
		client.get("/api/v1/setup/status");
		return client;
	}

	/**
	 * A client for the shared Mailpit container that catches every email the application sends.
	 */
	protected static MailpitClient mailpit() {
		return new MailpitClient("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025));
	}

	private static String s3Endpoint() {
		return "http://" + S3.getHost() + ":" + S3.getMappedPort(9000);
	}

	private static void createBucket() {
		try (S3Client client = S3Client.builder().endpointOverride(URI.create(s3Endpoint()))
			.region(Region.US_EAST_1)
			.credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(S3_ACCESS_KEY, S3_SECRET_KEY)))
			.forcePathStyle(true).build()) {
			client.createBucket((request) -> request.bucket(S3_BUCKET));
		}
	}

	@DynamicPropertySource
	static void clickHouseProperties(DynamicPropertyRegistry registry) {
		registry.add("prism.clickhouse.url", CLICKHOUSE::getHttpUrl);
		registry.add("prism.clickhouse.user", CLICKHOUSE::getUsername);
		registry.add("prism.clickhouse.password", CLICKHOUSE::getPassword);
		registry.add("prism.clickhouse.database", CLICKHOUSE::getDatabaseName);
		registry.add("prism.storage.endpoint", IntegrationTestBase::s3Endpoint);
		registry.add("prism.storage.region", () -> "us-east-1");
		registry.add("prism.storage.bucket", () -> S3_BUCKET);
		registry.add("prism.storage.access-key", () -> S3_ACCESS_KEY);
		registry.add("prism.storage.secret-key", () -> S3_SECRET_KEY);
		registry.add("prism.storage.path-style", () -> "true");
		registry.add("db-scheduler.polling-interval", () -> "1s");
		registry.add("prism.actor-build.async-flush-allowance", () -> "200ms");
		registry.add("prism.clickhouse.async-insert-busy-timeout", () -> "200ms");
		registry.add("prism.actor-build.enabled", () -> "false");
		registry.add("prism.clickhouse.events-rebuild.enabled", () -> "false");
		registry.add("prism.metrics.flush-interval", () -> "1h");
		registry.add("springdoc.api-docs.enabled", () -> "true");
		registry.add("spring.mail.host", MAILPIT::getHost);
		registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
		registry.add("spring.mail.username", () -> "");
		registry.add("spring.mail.password", () -> "");
		registry.add("prism.public-base-url", () -> "http://localhost:3000");
		registry.add("prism.auth.cookie-secure", () -> "false");
		registry.add("prism.auth.password.memory-kib", () -> "8");
		registry.add("prism.auth.password.iterations", () -> "1");
		registry.add("prism.client-ip.trusted-proxies", () -> "127.0.0.1/32,::1/128");
		registry.add("prism.mail.from", () -> "prism@localhost");
		registry.add("prism.mail.retry-backoff", () -> "1s");
		registry.add("prism.mail.encryption-key", () -> "ZGV2LW9ubHktbWFpbC1lbmNyeXB0aW9uLWtleS0zMmI=");
		registry.add("prism.totp.encryption-key", () -> "ZGV2LW9ubHktdG90cC1lbmNyeXB0aW9uLWtleS0zMmI=");
		registry.add("prism.totp.encryption-key-id", () -> "test");
		registry.add("spring.data.redis.host", DRAGONFLY::getHost);
		registry.add("spring.data.redis.port", () -> DRAGONFLY.getMappedPort(6379));
		registry.add("spring.data.redis.password", () -> "prism");
	}
}
