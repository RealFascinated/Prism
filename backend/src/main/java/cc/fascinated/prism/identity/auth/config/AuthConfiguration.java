package cc.fascinated.prism.identity.auth.config;

import cc.fascinated.prism.common.security.crypto.BoundedPasswordEncoder;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.core.convert.support.GenericConversionService;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({AuthProperties.class, TotpProperties.class})
public class AuthConfiguration {

	@Bean
	PasswordEncoder passwordEncoder(AuthProperties properties) {
		AuthProperties.Password password = properties.password();
		return new BoundedPasswordEncoder(
			new Argon2PasswordEncoder(16, 32, password.parallelism(), password.memoryKib(), password.iterations()),
			password.maxConcurrentHashes(), password.acquireTimeout());
	}

	/**
	 * The application transaction template, declared here because the session's {@link TransactionOperations} bean
	 * makes Spring Boot's auto-configured template back off.
	 *
	 * @param transactionManager the application transaction manager
	 * @return the template
	 */
	@Bean
	TransactionTemplate transactionTemplate(PlatformTransactionManager transactionManager) {
		return new TransactionTemplate(transactionManager);
	}

	/**
	 * Runs the Spring Session JDBC statements in a plain JDBC transaction. Without this bean the session repository
	 * takes the application's only transaction manager, the JPA one, and opens a Hibernate session for every request's
	 * session read.
	 *
	 * @param dataSource the application database
	 * @return the transaction operations Spring Session uses
	 */
	@Bean
	TransactionOperations springSessionTransactionOperations(DataSource dataSource) {
		TransactionTemplate template = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
		template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		template.afterPropertiesSet();
		return template;
	}

	/**
	 * Builds the session cookie. Its Max-Age is the idle session timeout so the browser keeps the cookie as long as the
	 * server would keep the session; {@link SessionCookieRefreshFilter} keeps that expiry sliding with use.
	 *
	 * @param properties supplies the cookie's security flag
	 * @param sessionTimeout the idle session timeout, shared with Spring Session
	 * @return the serializer Spring Session writes the cookie with
	 */
	@Bean
	CookieSerializer cookieSerializer(AuthProperties properties,
		@Value("${spring.session.timeout}") Duration sessionTimeout) {
		DefaultCookieSerializer serializer = new DefaultCookieSerializer();
		serializer.setCookieName("SESSION");
		serializer.setCookiePath("/");
		serializer.setCookieMaxAge((int) sessionTimeout.toSeconds());
		serializer.setUseHttpOnlyCookie(true);
		serializer.setUseSecureCookie(properties.cookieSecure());
		serializer.setSameSite("Lax");
		return serializer;
	}

	/**
	 * Loads a session only while its user is still active, so a disabled or deleted user is signed out on the very
	 * next request without a separate lookup per request. A session without a principal (not signed in) still loads.
	 *
	 * @return the customizer that replaces the session lookup query
	 */
	@Bean
	SessionRepositoryCustomizer<JdbcIndexedSessionRepository> activeUserSessionCustomizer() {
		return (sessionRepository) -> sessionRepository.setGetSessionQuery("""
			SELECT S.PRIMARY_ID, S.SESSION_ID, S.CREATION_TIME, S.LAST_ACCESS_TIME, S.MAX_INACTIVE_INTERVAL, SA.ATTRIBUTE_NAME, SA.ATTRIBUTE_BYTES
			FROM %TABLE_NAME% S
			LEFT JOIN %TABLE_NAME%_ATTRIBUTES SA ON S.PRIMARY_ID = SA.SESSION_PRIMARY_ID
			WHERE S.SESSION_ID = ?
			AND (S.PRINCIPAL_NAME IS NULL OR EXISTS (
				SELECT 1 FROM users U WHERE U.id = CAST(S.PRINCIPAL_NAME AS uuid) AND U.disabled_at IS NULL))
			""");
	}

	/**
	 * Stores the session's security context in the compact form of {@link LoginSessionContext}. A login session holds
	 * nothing else, so any other attribute is refused rather than serialised.
	 *
	 * @return the customizer that replaces the attribute serialisation
	 */
	@Bean
	SessionRepositoryCustomizer<JdbcIndexedSessionRepository> compactSessionContextCustomizer() {
		GenericConversionService conversionService = new GenericConversionService();
		conversionService.addConverter(Object.class, byte[].class, (attribute) -> {
			if (attribute instanceof SecurityContext context) {
				return LoginSessionContext.encode(context);
			}
			throw new IllegalArgumentException(
				"Sessions only store the security context, not " + attribute.getClass().getName());
		});
		conversionService.addConverter(byte[].class, Object.class, LoginSessionContext::decode);
		return (sessionRepository) -> sessionRepository.setConversionService(conversionService);
	}

	/**
	 * Applies {@link TouchThrottledSessionRepository} to the JDBC session store.
	 *
	 * @param properties supplies the touch interval, resolved lazily because this runs while beans are created
	 * @return the post-processor that wraps the store
	 */
	@Bean
	static BeanPostProcessor sessionTouchThrottle(ObjectProvider<AuthProperties> properties) {
		return new BeanPostProcessor() {
			@Override
			public Object postProcessAfterInitialization(Object bean, String beanName) {
				if (bean instanceof JdbcIndexedSessionRepository sessionRepository) {
					return new TouchThrottledSessionRepository(sessionRepository,
						properties.getObject().sessionTouchInterval());
				}
				return bean;
			}
		};
	}
}
