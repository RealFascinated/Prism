package cc.fascinated.prism.identity.access;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Pins how many Postgres statements an authenticated request costs, counted at the JDBC connection so Spring Session
 * and Hibernate are both included.
 */
@Import(StatementCountTests.CountingDataSourceConfiguration.class)
class StatementCountTests extends IntegrationTestBase {

	private static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();

	@TestConfiguration(proxyBeanMethods = false)
	static class CountingDataSourceConfiguration {

		@Bean
		static BeanPostProcessor countingDataSource() {
			return new BeanPostProcessor() {
				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					if (!(bean instanceof DataSource dataSource)) {
						return bean;
					}
					return new DelegatingDataSource(dataSource) {
						@Override
						public Connection getConnection() throws java.sql.SQLException {
							return counting(super.getConnection());
						}
					};
				}
			};
		}

		private static Connection counting(Connection connection) {
			return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
				new Class<?>[] {Connection.class}, (proxy, method, arguments) -> {
					if (method.getName().equals("prepareStatement")) {
						STATEMENTS.add((String) arguments[0]);
					}
					try {
						return method.invoke(connection, arguments);
					}
					catch (java.lang.reflect.InvocationTargetException exception) {
						throw exception.getCause();
					}
				});
		}
	}

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;

	private Account owner;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		AccountFixtures accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		Reply reply = owner.client().post("/api/v1/orgs/" + orgId + "/projects", "{\"name\":\"Web\",\"slug\":\"web\"}");
		assertThat(reply.status()).isEqualTo(201);
		projectId = UUID.fromString(reply.body().get("id").asString());
	}

	private List<String> statementsFor(String path, String body) throws Exception {
		STATEMENTS.clear();
		Reply reply = body == null ? owner.client().get(path) : owner.client().post(path, body);
		assertThat(reply.status()).isEqualTo(200);
		return STATEMENTS.stream().filter((sql) -> !sql.toLowerCase().contains("project_usage")).toList();
	}

	@Test
	void authMeCostsTwoStatementsAndNeverWritesTheSession() throws Exception {
		owner.client().get("/api/v1/auth/me");
		List<String> statements = statementsFor("/api/v1/auth/me", null);

		assertThat(statements).as(statements.toString()).hasSize(2);
		assertThat(statements).noneMatch((sql) -> sql.toLowerCase().startsWith("update spring_session"));
	}

	@Test
	void projectQueryCostsTwoStatements() throws Exception {
		String body = "{\"event_name\":\"purchase\",\"aggregation\":\"count\",\"interval\":\"1h\",\"from\":\""
			+ Instant.now().minusSeconds(7200) + "\",\"to\":\"" + Instant.now() + "\"}";
		statementsFor("/api/v1/projects/" + projectId + "/query", body);
		List<String> statements = statementsFor("/api/v1/projects/" + projectId + "/query", body);

		assertThat(statements).as(statements.toString()).hasSize(2);
	}

	@Test
	void staleSessionActivityIsRefreshedOnce() throws Exception {
		jdbcTemplate.update("UPDATE spring_session SET last_access_time = last_access_time - 3600000");
		STATEMENTS.clear();
		assertThat(owner.client().get("/api/v1/auth/me").status()).isEqualTo(200);
		assertThat(STATEMENTS).filteredOn((sql) -> sql.toLowerCase().startsWith("update spring_session")).hasSize(1);
	}
}
