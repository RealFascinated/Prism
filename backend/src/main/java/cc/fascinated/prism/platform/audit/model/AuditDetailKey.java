package cc.fascinated.prism.platform.audit.model;

/**
 * The only keys an audit event's detail may carry. The list is fixed so a secret (password, token, code, API key)
 * can never be attached by accident: adding a key is a deliberate change here.
 */
public enum AuditDetailKey {

	NAME("name"),
	SLUG("slug"),
	EMAIL("email"),
	ROLE("role"),
	PREVIOUS_ROLE("previous_role"),
	KIND("kind"),
	KEY_PREFIX("key_prefix"),
	REASON("reason"),
	METHOD("method"),
	REVISION("revision"),
	VIA("via"),
	TOKEN("token"),
	POINTS("points"),
	FROM("from"),
	TO("to"),
	LABELS("labels"),
	HOST("host"),
	SITE("site");

	private final String value;

	AuditDetailKey(String value) {
		this.value = value;
	}

	public String value() {
		return value;
	}
}
