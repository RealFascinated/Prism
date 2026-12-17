package cc.fascinated.prism.minecraft.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks the {@code String} key that holds the server's identity. A missing key gets a new UUIDv7 written into the file
 * before the config is used; a present key must be a UUIDv7 or the load reports it as an invalid server ID.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface GeneratedServerId {
}
