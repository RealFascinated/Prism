package cc.fascinated.prism.analytics.query.dto;

import java.util.List;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/**
 * Writes the values of a series as a JSON array of numbers and nulls. A {@link SeriesValues} is written straight from its
 * primitive array; any other list is written element by element.
 */
public final class SeriesValuesSerializer extends ValueSerializer<List<Double>> {

	@Override
	public void serialize(List<Double> values, JsonGenerator generator, SerializationContext context) {
		generator.writeStartArray();
		if (values instanceof SeriesValues series) {
			for (int index = 0; index < series.size(); index++) {
				double value = series.doubleAt(index);
				if (Double.isNaN(value)) {
					generator.writeNull();
				} else {
					generator.writeNumber(value);
				}
			}
		} else {
			for (Double value : values) {
				if (value == null) {
					generator.writeNull();
				} else {
					generator.writeNumber(value);
				}
			}
		}
		generator.writeEndArray();
	}
}
