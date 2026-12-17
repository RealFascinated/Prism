package cc.fascinated.prism.minecraft.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Bounds a {@link java.time.Duration} key. The bounds use the file's own form, such as {@code 5s} or {@code 30m}.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface DurationRange {

	/**
	 * The shortest accepted duration.
	 *
	 * @return the inclusive lower bound, written as {@code 10s} or {@code 1m}
	 */
	String min();

	/**
	 * The longest accepted duration.
	 *
	 * @return the inclusive upper bound, written as {@code 10s} or {@code 1m}
	 */
	String max();
}
