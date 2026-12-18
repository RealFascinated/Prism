package cc.fascinated.prism.analytics.actor.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

class ActorKindEndpointTests extends IntegrationTestBase {

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	@Test
	void newProjectsEnableTheKindsTheirTypeDefaultsTo() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID generic = createProject(owner, orgId, "generic", "generic");
		UUID web = createProject(owner, orgId, "web", "web");
		UUID minecraft = createProject(owner, orgId, "minecraft", "minecraft");

		assertThat(kindNames(owner, generic)).containsExactly("actor");
		assertThat(kindNames(owner, web)).containsExactly("actor", "visitor");
		assertThat(kindNames(owner, minecraft)).containsExactly("actor", "player");

		JsonNode visitor = kindNamed(owner.client().get(kindsPath(web)), "visitor");
		assertThat(visitor.get("label").asString()).isEqualTo("Visitor");
		assertThat(visitor.get("revision").asLong()).isEqualTo(1);
		assertThat(visitor.get("pending").asBoolean()).isFalse();
		assertThat(visitor.get("receiptUntil").isNull()).isTrue();
		assertThat(visitor.get("rules").get("mode").asString()).isEqualTo("INACTIVITY");
	}

	@Test
	void regressionNewMinecraftProjectAnswersPresenceAndRetentionBeforeAnyEvent() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = createProject(owner, accounts().createOrg(owner), "minecraft", "minecraft");
		String window = "\"from\":\"2026-12-01T00:00:00Z\",\"to\":\"2026-12-08T00:00:00Z\"";

		Reply presence = owner.client().post(queryPath(projectId), "{\"source\":\"actors\",\"actor_kind\":\"player\","
			+ window + ",\"presence\":{\"measure\":\"retained_reach\"}}");
		assertThat(presence.status()).isEqualTo(200);
		assertThat(presence.body().get("presence").get("status").asString()).isEqualTo("building");

		Reply retention = owner.client().post(queryPath(projectId), "{\"source\":\"actors\",\"actor_kind\":\"player\","
			+ window + ",\"aggregation\":\"retention_curve\",\"cohort_matrix\":{\"period\":\"day\","
			+ "\"variant\":\"exact\",\"horizon_days\":7}}");
		assertThat(retention.status()).isEqualTo(200);
		assertThat(retention.body().get("cohort_matrix").get("status").asString()).isEqualTo("building");
	}

	private static String kindsPath(UUID projectId) {
		return "/api/v1/projects/" + projectId + "/actor-kinds";
	}

	private static String queryPath(UUID projectId) {
		return "/api/v1/projects/" + projectId + "/query";
	}

	private UUID createProject(Account owner, UUID orgId, String slug, String type) throws Exception {
		Reply reply = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"" + slug + "\",\"slug\":\"" + slug + "\",\"type\":\"" + type + "\"}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	private static List<String> kindNames(Account owner, UUID projectId) throws Exception {
		Reply listing = owner.client().get(kindsPath(projectId));
		assertThat(listing.status()).isEqualTo(200);
		List<String> names = new ArrayList<>();
		for (JsonNode candidate : listing.body()) {
			names.add(candidate.get("kind").asString());
		}
		return names;
	}

	private static JsonNode kindNamed(Reply listing, String kind) {
		for (JsonNode candidate : listing.body()) {
			if (candidate.get("kind").asString().equals(kind)) {
				return candidate;
			}
		}
		throw new AssertionError("No kind " + kind + " in listing");
	}
}
