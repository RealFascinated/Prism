package cc.fascinated.prism.tenancy.project.icon;

import jakarta.servlet.MultipartConfigElement;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.servlet.MultipartConfigFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;

/**
 * Derives every upload limit from {@link IconProperties#maxUploadSize()}, so they cannot drift apart.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IconProperties.class)
public class IconConfiguration {

	private static final DataSize MULTIPART_OVERHEAD = DataSize.ofKilobytes(64);

	/**
	 * Limits the file to the icon size and the whole request to the file plus the multipart envelope, so a file at the
	 * limit is not refused for its framing.
	 *
	 * @param properties the icon limits
	 * @return the multipart configuration the servlet container enforces
	 */
	@Bean
	public MultipartConfigElement multipartConfigElement(IconProperties properties) {
		MultipartConfigFactory factory = new MultipartConfigFactory();
		factory.setMaxFileSize(properties.maxUploadSize());
		factory.setMaxRequestSize(requestLimit(properties));
		return factory.createMultipartConfig();
	}

	/**
	 * Lets Tomcat read the rest of a body it already refused, up to the multipart request limit. Past the default
	 * 2 MB swallow limit Tomcat resets the connection while the client is still sending, so the client sees a network
	 * error instead of the {@code 413} problem.
	 *
	 * @param properties the icon limits
	 * @return the Tomcat customisation
	 */
	@Bean
	public WebServerFactoryCustomizer<TomcatServletWebServerFactory> swallowLimitCustomizer(
		IconProperties properties) {
		return (factory) -> factory.addConnectorCustomizers(
			(connector) -> ((AbstractHttp11Protocol<?>) connector.getProtocolHandler())
				.setMaxSwallowSize((int) requestLimit(properties).toBytes()));
	}

	private static DataSize requestLimit(IconProperties properties) {
		return DataSize.ofBytes(properties.maxUploadSize().toBytes() + MULTIPART_OVERHEAD.toBytes());
	}
}
