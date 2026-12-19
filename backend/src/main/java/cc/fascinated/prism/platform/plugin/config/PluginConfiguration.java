package cc.fascinated.prism.platform.plugin.config;

import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PluginProperties.class)
public class PluginConfiguration {

	/**
	 * The client that reads the manifest from S3 on each update request. The timeouts are short because a caller waits
	 * on it and a stalled S3 should fail fast as a 502.
	 *
	 * @return the RestClient used for manifest reads
	 */
	@Bean
	RestClient pluginManifestRestClient() {
		SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
		requestFactory.setConnectTimeout(Duration.ofSeconds(3));
		requestFactory.setReadTimeout(Duration.ofSeconds(5));
		return RestClient.builder().requestFactory(requestFactory).build();
	}
}
