package cc.fascinated.prism.analytics.ingest.parse;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.ingest.parse.ParsedBatch.Shape;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads an ingest body in one streaming pass into the typed fields the validator needs, without building a JSON tree.
 * Whatever a JSON tree reader would accept or refuse, this accepts or refuses too: a syntax error anywhere refuses the
 * whole body, a repeated field keeps its last value and keeps its first position, and text after the root object refuses it. Metric points stay as small trees, because they are rare and judged field by field.
 */
@Component
public class IngestBatchParser {

	private final JsonMapper jsonMapper;

	public IngestBatchParser(JsonMapper jsonMapper) {
		this.jsonMapper = jsonMapper;
	}

	/**
	 * Reads one body.
	 *
	 * @param body the decompressed request body
	 * @return the parsed batch, or {@link ParsedBatch#INVALID} when the body is not a JSON object
	 */
	public ParsedBatch parse(byte[] body) {
		try (JsonParser parser = jsonMapper.createParser(body)) {
			if (parser.nextToken() != JsonToken.START_OBJECT) {
				return ParsedBatch.INVALID;
			}
			String batchId = null;
			String sentAt = null;
			Shape eventsShape = Shape.ABSENT;
			List<ParsedEvent> events = List.of();
			Shape metricsShape = Shape.ABSENT;
			List<JsonNode> metrics = List.of();
			String name;
			while ((name = parser.nextName()) != null) {
				JsonToken token = parser.nextToken();
				switch (name) {
					case "batch_id" -> batchId = stringOrNull(parser, token);
					case "sent_at" -> sentAt = stringOrNull(parser, token);
					case "events" -> {
						eventsShape = shapeOf(token);
						events = token == JsonToken.START_ARRAY ? readEvents(parser) : skipped(parser, List.of());
					}
					case "metrics" -> {
						metricsShape = shapeOf(token);
						metrics = token == JsonToken.START_ARRAY ? readMetrics(parser) : skipped(parser, List.of());
					}
					default -> parser.skipChildren();
				}
			}
			if (parser.nextToken() != null) {
				return ParsedBatch.INVALID;
			}
			return new ParsedBatch(true, batchId, sentAt, eventsShape, events, metricsShape, metrics,
				actorKindsOf(events));
		} catch (JacksonException exception) {
			return ParsedBatch.INVALID;
		}
	}

	private static <T> List<T> skipped(JsonParser parser, List<T> empty) {
		parser.skipChildren();
		return empty;
	}

	private static Shape shapeOf(JsonToken token) {
		if (token == JsonToken.VALUE_NULL) {
			return Shape.ABSENT;
		}
		return token == JsonToken.START_ARRAY ? Shape.ARRAY : Shape.OTHER;
	}

	private static String stringOrNull(JsonParser parser, JsonToken token) {
		if (token == JsonToken.VALUE_STRING) {
			return parser.getString();
		}
		parser.skipChildren();
		return null;
	}

	private List<ParsedEvent> readEvents(JsonParser parser) {
		List<ParsedEvent> events = new ArrayList<>();
		JsonToken token;
		while ((token = parser.nextToken()) != JsonToken.END_ARRAY) {
			events.add(token == JsonToken.START_OBJECT ? readEvent(parser) : notAnEvent(parser));
		}
		return events;
	}

	private static ParsedEvent notAnEvent(JsonParser parser) {
		parser.skipChildren();
		return ParsedEvent.NOT_AN_EVENT;
	}

	private ParsedEvent readEvent(JsonParser parser) {
		boolean hasProjectId = false;
		String eventName = null;
		Object timestamp = null;
		Double value = null;
		boolean valueInvalid = false;
		Object clientIp = null;
		Object actorKind = null;
		Object actorId = null;
		Object properties = null;
		String name;
		while ((name = parser.nextName()) != null) {
			JsonToken token = parser.nextToken();
			switch (name) {
				case "project_id" -> {
					hasProjectId = true;
					parser.skipChildren();
				}
				case "event_name" -> eventName = stringOrNull(parser, token);
				case "timestamp" -> timestamp = optionalString(parser, token);
				case "value" -> {
					value = null;
					valueInvalid = false;
					if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT) {
						double number = parser.getDoubleValue();
						if (Double.isFinite(number)) {
							value = number;
						} else {
							valueInvalid = true;
						}
					} else if (token != JsonToken.VALUE_NULL) {
						valueInvalid = true;
						parser.skipChildren();
					}
				}
				case "client_ip" -> clientIp = optionalString(parser, token);
				case "actor_kind" -> actorKind = presentString(parser, token);
				case "actor_id" -> actorId = presentString(parser, token);
				case "properties" -> properties = readProperties(parser, token);
				default -> parser.skipChildren();
			}
		}
		return new ParsedEvent(true, hasProjectId, eventName, timestamp, value, valueInvalid, clientIp, actorKind,
			actorId, properties);
	}

	/** A string, {@code null} for an absent or null field, or the marker for any other type. */
	private static Object optionalString(JsonParser parser, JsonToken token) {
		if (token == JsonToken.VALUE_NULL) {
			return null;
		}
		return presentString(parser, token);
	}

	/** A string, or the marker for any other type including {@code null}, for a field that was sent. */
	private static Object presentString(JsonParser parser, JsonToken token) {
		if (token == JsonToken.VALUE_STRING) {
			return parser.getString();
		}
		parser.skipChildren();
		return ParsedEvent.NOT_A_STRING;
	}

	private static Object readProperties(JsonParser parser, JsonToken token) {
		if (token == JsonToken.VALUE_NULL) {
			return null;
		}
		if (token != JsonToken.START_OBJECT) {
			parser.skipChildren();
			return ParsedEvent.NOT_AN_OBJECT;
		}
		Map<String, Object> properties = new LinkedHashMap<>();
		String key;
		while ((key = parser.nextName()) != null) {
			properties.put(key, readPropertyValue(parser, parser.nextToken()));
		}
		return properties;
	}

	private static Object readPropertyValue(JsonParser parser, JsonToken token) {
		switch (token) {
			case VALUE_STRING:
				return parser.getString();
			case VALUE_TRUE:
				return Boolean.TRUE;
			case VALUE_FALSE:
				return Boolean.FALSE;
			case VALUE_NUMBER_INT:
				return parser.getNumberType() == JsonParser.NumberType.BIG_INTEGER
					? ParsedEvent.INVALID_PROPERTY_VALUE : (Object) parser.getLongValue();
			case VALUE_NUMBER_FLOAT:
				double number = parser.getDoubleValue();
				return Double.isFinite(number) ? (Object) number : ParsedEvent.INVALID_PROPERTY_VALUE;
			default:
				parser.skipChildren();
				return ParsedEvent.INVALID_PROPERTY_VALUE;
		}
	}

	private List<JsonNode> readMetrics(JsonParser parser) {
		List<JsonNode> metrics = new ArrayList<>();
		while (parser.nextToken() != JsonToken.END_ARRAY) {
			metrics.add(parser.readValueAsTree());
		}
		return metrics;
	}

	private static Set<String> actorKindsOf(List<ParsedEvent> events) {
		Set<String> kinds = new HashSet<>();
		for (ParsedEvent event : events) {
			if (event.actorKind() instanceof String kind && ActorKindNames.isWellFormed(kind)) {
				kinds.add(kind);
			}
		}
		return kinds;
	}
}
