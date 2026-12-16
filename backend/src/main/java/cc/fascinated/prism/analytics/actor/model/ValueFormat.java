package cc.fascinated.prism.analytics.actor.model;

/**
 * The value formats a pack may declare. Each name is a predefined validator, so a pack never brings its own pattern.
 */
public enum ValueFormat {
	CANONICAL_UUID,
	UUIDV7,
	DNS,
	PRINTABLE,
	ISO_ALPHA2,
	PLATFORM,
	TEXT
}
