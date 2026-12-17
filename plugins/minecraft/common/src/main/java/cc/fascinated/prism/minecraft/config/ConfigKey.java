package cc.fascinated.prism.minecraft.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field as one key of its section. The field's initial value is the default written into a new file. The
 * comment is rewritten above the key on every sync, so comments belong to the code, not to the file.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface ConfigKey {

	/**
	 * The key as written in the file.
	 *
	 * @return the key, or empty to use the field name in kebab-case
	 */
	String name() default "";

	/**
	 * The one-line comment written above the key.
	 *
	 * @return the comment, or empty for none
	 */
	String comment() default "";
}
