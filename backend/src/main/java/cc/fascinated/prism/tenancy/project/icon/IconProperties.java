package cc.fascinated.prism.tenancy.project.icon;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Project icon limits, bound from {@code prism.icon}. The upload size is the single source for the image check, the
 * multipart limits and the connection-level swallow limit, see {@link IconConfiguration}.
 *
 * @param maxUploadSize largest accepted icon file
 */
@ConfigurationProperties("prism.icon")
public record IconProperties(@DefaultValue("5MB") DataSize maxUploadSize) {
}
