package cc.fascinated.prism.analytics.ingest.parse;

import java.util.Map;

/**
 * One element of a batch's {@code events} array as the streaming parser read it: the fields the validator judges, typed
 * but not yet checked, so the validator can report the first failing check in its fixed order whatever order the client
 * sent the fields in. A repeated field keeps its last value, like a JSON tree would.
 * <p>
 * The string fields hold the {@link String}, {@code null} when the field is absent or {@code null}, or
 * {@link #NOT_A_STRING} when the client sent another type. The actor fields tell absent ({@code null}) from sent, because
 * an explicit {@code null} is not absent for them.
 *
 * @param object       whether the element was a JSON object; when it was not, every other field is empty
 * @param hasProjectId whether the event carried a {@code project_id} field of any value
 * @param eventName    the {@code event_name} string, or {@code null} when it is anything else
 * @param timestamp    the {@code timestamp} field
 * @param value        the {@code value} number, or {@code null} when absent or {@code null}
 * @param valueInvalid whether {@code value} was sent but is not a finite number
 * @param clientIp     the {@code client_ip} field
 * @param actorKind    the {@code actor_kind} field
 * @param actorId      the {@code actor_id} field
 * @param properties   {@code null} when absent or {@code null}, {@link #NOT_AN_OBJECT} when another type, otherwise the
 *                     sent properties in order as a map whose values are {@link String}, {@link Boolean}, {@link Long},
 *                     {@link Double} or {@link #INVALID_PROPERTY_VALUE}
 */
public record ParsedEvent(boolean object, boolean hasProjectId, String eventName, Object timestamp, Double value,
	boolean valueInvalid, Object clientIp, Object actorKind, Object actorId, Object properties) {

	/** Marks a string field the client sent as another type. */
	public static final Object NOT_A_STRING = new Object();
	/** Marks a {@code properties} field the client sent as another type than an object. */
	public static final Object NOT_AN_OBJECT = new Object();
	/** Marks a property value that is not a string, a boolean, a 64-bit integer or a finite number. */
	public static final Object INVALID_PROPERTY_VALUE = new Object();

	/** The element of an {@code events} array that is not an object. */
	public static final ParsedEvent NOT_AN_EVENT = new ParsedEvent(false, false, null, null, null, false, null, null,
		null, null);

	/**
	 * Returns the sent properties as an ordered map.
	 *
	 * @return the properties, which the caller owns and may change
	 */
	@SuppressWarnings("unchecked")
	public Map<String, Object> propertyMap() {
		return (Map<String, Object>) properties;
	}
}
