package cc.fascinated.prism.identity.access;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DelegatingDataSource;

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

	private Account owner;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		owner = accounts().signUp();
		accounts().createOrg(owner);
	}

	private List<String> statementsFor(String path) throws Exception {
		STATEMENTS.clear();
		Reply reply = owner.client().get(path);
		assertThat(reply.status()).isEqualTo(200);
		return STATEMENTS.stream().filter((sql) -> !sql.toLowerCase().contains("project_usage")).toList();
	}

	@Test
	void authMeCostsTwoStatementsAndNeverWritesTheSession() throws Exception {
		List<String> statements = statementsFor("/api/v1/auth/me");

		assertThat(statements).as(statements.toString()).hasSize(2);
		assertThat(statements).noneMatch((sql) -> sql.toLowerCase().startsWith("update spring_session"));
	}

	@Test
	void staleSessionActivityIsRefreshedOnce() throws Exception {
		jdbcTemplate.update("UPDATE spring_session SET last_access_time = last_access_time - 3600000");
		STATEMENTS.clear();
		assertThat(owner.client().get("/api/v1/auth/me").status()).isEqualTo(200);
		assertThat(STATEMENTS).filteredOn((sql) -> sql.toLowerCase().startsWith("update spring_session")).hasSize(1);
	}
}
