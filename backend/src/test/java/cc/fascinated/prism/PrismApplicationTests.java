package cc.fascinated.prism;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

class PrismApplicationTests extends IntegrationTestBase {

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	void noDefaultUserDetailsService() {
		assertThat(applicationContext.getBeanNamesForType(UserDetailsService.class)).isEmpty();
	}
}
