package cc.fascinated.prism.common.validation;

import com.networknt.schema.Error;
import java.util.Comparator;

/**
 * Orders JSON-schema errors by where they occur in the document, so the error a caller is told about does not depend on
 * the order the schema library reports them in.
 */
public final class SchemaErrors {

	/** Orders errors by the instance location they fail on, earliest first. */
	public static final Comparator<Error> BY_INSTANCE_LOCATION =
		Comparator.comparing((Error error) -> error.getInstanceLocation().toString());
}
