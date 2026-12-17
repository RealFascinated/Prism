package cc.fascinated.prism.minecraft.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes a {@code String} key mandatory. A blank value is reported with this message, which tells the admin what to
 * enter.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface Required {

	/**
	 * The fault text shown when the value is blank.
	 *
	 * @return one short sentence for the admin
	 */
	String message();
}
