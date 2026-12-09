package cc.fascinated.prism.clickhouse;

import com.clickhouse.client.api.Client;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ClickHouseProperties.class)
public class ClickHouseConfiguration {

	/**
	 * Creates the application-wide client-v2 {@link Client}; it is thread-safe and closed on shutdown.
	 *
	 * @param properties connection settings
	 * @return the shared client
	 */
	@Bean(destroyMethod = "close")
	public Client clickHouseClient(ClickHouseProperties properties) {
		return new Client.Builder()
			.addEndpoint(properties.url())
			.setUsername(properties.user())
			.setPassword(properties.password())
			.setDefaultDatabase(properties.database())
			.build();
	}

	/**
	 * Creates the migrator and applies pending migrations as soon as the bean is initialised, so a failure aborts
	 * startup before anything can use the schema.
	 *
	 * @param client the shared client
	 * @return the migrator
	 */
	@Bean(initMethod = "migrate")
	public ClickHouseMigrator clickHouseMigrator(Client client) {
		return new ClickHouseMigrator(client, ClickHouseMigrator.DEFAULT_LOCATION_PATTERN);
	}
}
