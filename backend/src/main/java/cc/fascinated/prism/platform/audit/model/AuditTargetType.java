package cc.fascinated.prism.platform.audit.model;

/**
 * The kind of thing an audit event is about; the wire value is lowercase.
 */
public enum AuditTargetType {

	USER("user"),
	ORG("org"),
	PROJECT("project"),
	INVITE("invite"),
	API_KEY("api_key"),
	ACCESS_TOKEN("access_token"),
	DASHBOARD("dashboard"),
	METRIC("metric"),
	MINECRAFT_SERVER("minecraft_server"),
	MINECRAFT_DOMAIN("minecraft_domain"),
	MINECRAFT_VOTE_SITE("minecraft_vote_site"),
	SEGMENT("segment");

	private final String value;

	AuditTargetType(String value) {
		this.value = value;
	}

	public String value() {
		return value;
	}
}
