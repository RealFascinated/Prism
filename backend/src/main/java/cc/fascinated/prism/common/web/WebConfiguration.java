package cc.fascinated.prism.common.web;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import cc.fascinated.prism.common.web.ip.ClientIpProperties;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({WebProperties.class, PublicUrlProperties.class, ClientIpProperties.class})
public class WebConfiguration {
}
