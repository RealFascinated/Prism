package cc.fascinated.prism.analytics.metadata.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SegmentEndpointTests extends IntegrationTestBase {

	private static final String RETURNING_PREDICATE = "{\"type\":\"event_count\",\"event_name\":\"player.join\",\"min\":2,"
		+ "\"from\":\"2026-12-01\",\"to\":\"2026-12-31\"}";

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	private record Tenant(Account owner, UUID orgId, UUID projectId) {
	}

	private Tenant project(String slug) throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		return new Tenant(owner, orgId, ProjectFixtures.createProject(owner, orgId, slug));
	}

	private static String base(Tenant tenant) {
		return "/api/v1/projects/" + tenant.projectId() + "/segments";
	}

	/**
	 * Marks an event name as recorded for the project, which the segment endpoints require before a predicate may name it.
	 */
	private void recordEvent(Tenant tenant, String eventName) {
		jdbcTemplate.update("INSERT INTO event_definitions (project_id, event_name, first_seen, last_seen) "
			+ "VALUES (?, ?, now(), now())", tenant.projectId(), eventName);
	}

	private static String body(String name, String predicate) {
		return "{\"name\":\"" + name + "\",\"predicate\":" + predicate + "}";
	}

	private static String update(long expectedRevision, String name, String predicate) {
		return "{\"expected_revision\":" + expectedRevision + ",\"name\":\"" + name + "\",\"predicate\":" + predicate + "}";
	}

	@Test
	void crudRoundTripsAndStaleRevisionsDuplicateNamesAndUnknownEventsAreRefused() throws Exception {
		Tenant tenant = project("segments-crud");
		recordEvent(tenant, "player.join");

		assertProblem(tenant.owner().client().post(base(tenant), body("Returning", "{\"type\":\"event_count\","
			+ "\"event_name\":\"player.ghost\",\"min\":1,\"from\":\"2026-12-01\",\"to\":\"2026-12-31\"}")), 400,
			"unknown_event_name");
		assertProblem(tenant.owner().client().post(base(tenant), body("Returning", RETURNING_PREDICATE.replace(
			"\"min\":2", "\"min\":0"))), 400, "invalid_segment");

		Reply created = tenant.owner().client().post(base(tenant), body("Returning", RETURNING_PREDICATE));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.body().get("revision").asLong()).isEqualTo(1L);
		String path = base(tenant) + "/" + created.body().get("id").asString();
		assertProblem(tenant.owner().client().post(base(tenant), body("Returning", RETURNING_PREDICATE)), 409,
			"segment_exists");

		Reply updated = tenant.owner().client().put(path, update(1L, "Regulars", RETURNING_PREDICATE));
		assertThat(updated.status()).isEqualTo(200);
		assertThat(updated.body().get("name").asString()).isEqualTo("Regulars");
		assertThat(updated.body().get("revision").asLong()).isEqualTo(2L);
		assertProblem(tenant.owner().client().put(path, update(1L, "Late", RETURNING_PREDICATE)), 409,
			"version_conflict");
		assertProblem(tenant.owner().client().delete(path + "?expectedRevision=1"), 409, "version_conflict");

		assertThat(tenant.owner().client().delete(path + "?expectedRevision=2").status()).isEqualTo(204);
		assertProblem(tenant.owner().client().get(path), 404, "segment_not_found");
	}

	@Test
	void outsidersViewersAndSegmentsOfAnotherProjectAreRefused() throws Exception {
		Tenant tenant = project("segments-access");
		Tenant other = project("segments-other");
		recordEvent(tenant, "player.join");
		Account outsider = accounts().signUp();
		Account viewer = accounts().signUp();
		accounts().addOrgMember(tenant.orgId(), viewer, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, tenant.projectId(), tenant.orgId(), viewer, "VIEWER");
		String segmentId = tenant.owner().client().post(base(tenant), body("Returning", RETURNING_PREDICATE))
			.body().get("id").asString();
		String path = base(tenant) + "/" + segmentId;

		assertProblem(outsider.client().get(base(tenant)), 404, "project_not_found");
		assertProblem(viewer.client().post(base(tenant), body("Other", RETURNING_PREDICATE)), 403, "forbidden");
		assertThat(viewer.client().get(base(tenant)).body()).hasSize(1);
		assertProblem(other.owner().client().get(base(other) + "/" + segmentId), 404, "segment_not_found");
	}
}
