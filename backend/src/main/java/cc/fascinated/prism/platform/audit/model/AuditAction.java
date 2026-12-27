package cc.fascinated.prism.platform.audit.model;

/**
 * Everything the audit log records. The wire value is a dotted lowercase name whose first segment groups the
 * actions, so the log can be filtered by prefix (for example {@code project.}).
 */
public enum AuditAction {

	USER_LOGIN("user.login"),
	USER_LOGIN_FAILED("user.login_failed"),
	USER_PASSWORD_RESET("user.password_reset"),
	USER_EMAIL_VERIFIED("user.email_verified"),
	TWO_FACTOR_ENABLED("two_factor.enabled"),
	TWO_FACTOR_DISABLED("two_factor.disabled"),
	TWO_FACTOR_RESET("two_factor.reset"),
	ORG_CREATED("org.created"),
	ORG_DELETED("org.deleted"),
	ORG_MEMBER_ROLE_CHANGED("org.member_role_changed"),
	ORG_MEMBER_REMOVED("org.member_removed"),
	ORG_MEMBER_LEFT("org.member_left"),
	INVITE_CREATED("invite.created"),
	INVITE_REVOKED("invite.revoked"),
	INVITE_ACCEPTED("invite.accepted"),
	PROJECT_CREATED("project.created"),
	PROJECT_ARCHIVED("project.archived"),
	PROJECT_UNARCHIVED("project.unarchived"),
	PROJECT_DELETED("project.deleted"),
	PROJECT_DATA_DELETED("project.data_deleted"),
	PROJECT_MEMBER_ADDED("project.member_added"),
	PROJECT_MEMBER_CHANGED("project.member_changed"),
	PROJECT_MEMBER_REMOVED("project.member_removed"),
	API_KEY_CREATED("api_key.created"),
	API_KEY_REVOKED("api_key.revoked"),
	ACCESS_TOKEN_CREATED("access_token.created"),
	ACCESS_TOKEN_REVOKED("access_token.revoked"),
	DASHBOARD_CREATED("dashboard.created"),
	DASHBOARD_UPDATED("dashboard.updated"),
	DASHBOARD_DELETED("dashboard.deleted"),
	DASHBOARD_RESTORED("dashboard.restored"),
	METRIC_DELETED("metric.deleted"),
	METRIC_DATA_DELETED("metric.data_deleted"),
	MINECRAFT_SERVER_RENAMED("minecraft_server.renamed"),
	MINECRAFT_SERVERS_REORDERED("minecraft_server.reordered"),
	MINECRAFT_SERVER_ARCHIVED("minecraft_server.archived"),
	MINECRAFT_SERVER_RESTORED("minecraft_server.restored"),
	MINECRAFT_SERVER_DELETION_REQUESTED("minecraft_server.deletion_requested"),
	MINECRAFT_SERVER_DELETED("minecraft_server.deleted"),
	MINECRAFT_DOMAIN_CREATED("minecraft_domain.created"),
	MINECRAFT_DOMAIN_UPDATED("minecraft_domain.updated"),
	MINECRAFT_DOMAIN_DELETED("minecraft_domain.deleted"),
	MINECRAFT_VOTE_SITE_CREATED("minecraft_vote_site.created"),
	MINECRAFT_VOTE_SITE_UPDATED("minecraft_vote_site.updated"),
	MINECRAFT_VOTE_SITE_DELETED("minecraft_vote_site.deleted"),

	SEGMENT_CREATED("segment.created"),
	SEGMENT_UPDATED("segment.updated"),
	SEGMENT_DELETED("segment.deleted");

	private final String value;

	AuditAction(String value) {
		this.value = value;
	}

	public String value() {
		return value;
	}
}
