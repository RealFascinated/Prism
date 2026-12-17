package cc.fascinated.prism.minecraft.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Bounds an {@code int} key. A value outside the bounds is reported with the bounds in the message, so the admin sees
 * the accepted range without a separate description.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface IntRange {

	/**
	 * The smallest accepted value.
	 *
	 * @return the inclusive lower bound
	 */
	int min();

	/**
	 * The largest accepted value.
	 *
	 * @return the inclusive upper bound
	 */
	int max();
}
