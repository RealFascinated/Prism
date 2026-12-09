package cc.fascinated.prism.common.web;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({WebProperties.class, PublicUrlProperties.class, ClientIpProperties.class})
public class WebConfiguration {
}
