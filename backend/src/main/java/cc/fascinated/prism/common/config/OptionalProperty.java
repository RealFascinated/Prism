package cc.fascinated.prism.common.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a DTO field whose JSON property may be left out or sent as {@code null}. Every other DTO field is required in
 * the OpenAPI spec, so this is the one place that makes a field optional.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD})
public @interface OptionalProperty {
}
