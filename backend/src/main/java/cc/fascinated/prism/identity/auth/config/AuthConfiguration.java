package cc.fascinated.prism.identity.auth.config;

import cc.fascinated.prism.common.security.BoundedPasswordEncoder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.session.web.http.CookieSerializer;
import org.springframework.session.web.http.DefaultCookieSerializer;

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

	@Bean
	CookieSerializer cookieSerializer(AuthProperties properties) {
		DefaultCookieSerializer serializer = new DefaultCookieSerializer();
		serializer.setCookieName("SESSION");
		serializer.setCookiePath("/");
		serializer.setUseHttpOnlyCookie(true);
		serializer.setUseSecureCookie(properties.cookieSecure());
		serializer.setSameSite("Lax");
		return serializer;
	}
}
