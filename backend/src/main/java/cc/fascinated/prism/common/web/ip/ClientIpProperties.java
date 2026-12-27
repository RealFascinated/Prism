package cc.fascinated.prism.common.web.ip;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How the client IP is found, bound from {@code prism.client-ip}.
 *
 * @param header request header that carries the real client IP when the request came through a trusted proxy
 * @param trustedProxies addresses or CIDR ranges of the proxies allowed to set that header; empty means the header
 * is never trusted and the socket address is used
 */
@ConfigurationProperties("prism.client-ip")
public record ClientIpProperties(@DefaultValue("CF-Connecting-IP") String header,
	@DefaultValue List<String> trustedProxies) {
}
