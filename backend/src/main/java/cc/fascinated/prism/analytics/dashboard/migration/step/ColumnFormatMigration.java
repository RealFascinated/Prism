package cc.fascinated.prism.analytics.dashboard.migration.step;

import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import cc.fascinated.prism.analytics.dashboard.migration.DashboardMigration;

/**
 * Version 1 to 2: a table column's {@code scale} and {@code unit} are replaced by {@code format}.
 * <p>
 * A scale cannot be expressed as a format, so a column with a {@code scale} other than 1 loses both fields and shows
 * the raw value. Otherwise the unit becomes the closest format ({@code %} to {@code percent}, {@code ms} to
 * {@code milliseconds}, {@code s} to {@code seconds}, {@code B} and {@code bytes} to {@code bytes}) and any other unit
 * is dropped. A column that already has a {@code format} keeps it.
 */
@Component
public class ColumnFormatMigration implements DashboardMigration {

	private static final Map<String, String> FORMAT_OF_UNIT = Map.of(
		"%", "percent",
		"ms", "milliseconds",
		"s", "seconds",
		"B", "bytes",
		"bytes", "bytes");

	@Override
	public int fromVersion() {
		return 1;
	}

	@Override
	public void apply(ObjectNode document) {
		for (JsonNode panel : document.path("panels")) {
			JsonNode columns = panel.path("display").path("columns");
			for (JsonNode column : columns) {
				if (column instanceof ObjectNode columnObject) {
					migrateColumn(columnObject);
				}
			}
		}
	}

	private static void migrateColumn(ObjectNode column) {
		JsonNode scale = column.remove("scale");
		JsonNode unit = column.remove("unit");
		if (column.has("format") || unit == null || !unit.isString()) {
			return;
		}
		boolean scaled = scale != null && scale.isNumber() && scale.asDouble() != 1.0;
		String format = scaled ? null : FORMAT_OF_UNIT.get(unit.asString());
		if (format != null) {
			column.put("format", format);
		}
	}
}
