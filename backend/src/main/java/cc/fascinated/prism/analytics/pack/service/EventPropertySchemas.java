package cc.fascinated.prism.analytics.pack.service;

import cc.fascinated.prism.analytics.pack.model.ProjectPack.EventDescriptor;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaException;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiles the per-event property schemas a pack declares, once at load, so a malformed schema stops the application
 * from starting instead of failing on the first event that reaches it.
 */
public final class EventPropertySchemas {

	private static final SchemaRegistry SCHEMA_REGISTRY = SchemaRegistry.withDefaultDialect(
		SpecificationVersion.DRAFT_2020_12);

	/** The 2020-12 meta-schema, which the library does not apply to a schema it compiles. */
	private static final Schema META_SCHEMA = SCHEMA_REGISTRY.getSchema(
		SchemaLocation.of("https://json-schema.org/draft/2020-12/schema"));

	/**
	 * Compiles the schema of every event that declares one.
	 *
	 * @param events the event catalogue of a pack
	 * @return the compiled schemas keyed by event name, in catalogue order; empty when no event declares one
	 * @throws IllegalArgumentException when a declared schema is not a JSON object or is not a valid JSON Schema
	 */
	public static Map<String, Schema> compile(List<EventDescriptor> events) {
		Map<String, Schema> schemas = new LinkedHashMap<>();
		for (EventDescriptor event : events) {
			if (event.schema() == null) {
				continue;
			}
			if (!event.schema().isObject()) {
				throw new IllegalArgumentException("event " + event.name() + " schema must be a JSON object");
			}
			List<Error> metaErrors = META_SCHEMA.validate(event.schema());
			if (!metaErrors.isEmpty()) {
				throw new IllegalArgumentException("event " + event.name() + " schema is not a valid JSON Schema: "
					+ metaErrors.get(0).getMessage());
			}
			try {
				schemas.put(event.name(), SCHEMA_REGISTRY.getSchema(event.schema()));
			} catch (SchemaException exception) {
				throw new IllegalArgumentException("event " + event.name() + " schema is not a valid JSON Schema: "
					+ exception.getMessage(), exception);
			}
		}
		return schemas;
	}
}
