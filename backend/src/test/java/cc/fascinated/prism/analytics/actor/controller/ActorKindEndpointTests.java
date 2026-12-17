package cc.fascinated.prism.analytics.actor.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.service.ActorBuildService;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.ActorFixtures;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

class ActorKindEndpointTests extends IntegrationTestBase {

	private static final String READER_RULES = "{\"version\":1,\"kind\":\"reader\",\"label\":\"Reader\","
		+ "\"keyKinds\":[\"PUBLIC\"],\"identity\":{\"field\":\"reader_id\",\"format\":\"TEXT\"},\"required\":{},"
		+ "\"partition\":null,\"mode\":\"INACTIVITY\",\"streams\":[],\"inactivitySeconds\":600,"
		+ "\"activity\":[\"page_view\"],\"acquisition\":[]}";

	private static final String VISITOR_ACTIVITY_ONLY_RULES = "{\"version\":1,\"kind\":\"visitor\",\"label\":\"Visitor\","
		+ "\"keyKinds\":[\"PUBLIC\",\"SECRET\"],\"identity\":{\"field\":\"visitor_id\",\"format\":\"TEXT\"},"
		+ "\"required\":{},\"partition\":null,\"mode\":\"INACTIVITY\",\"streams\":[],\"inactivitySeconds\":1800,"
		+ "\"activity\":[\"page_view\"],\"acquisition\":[]}";

	private static final String VISITOR_OTHER_IDENTITY_RULES = VISITOR_ACTIVITY_ONLY_RULES.replace("visitor_id",
		"vid");

	@Autowired
	private ActorBuildService buildService;

	@Autowired
	private Client client;

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	@Test
	@Disabled("bug: E05")
	void regressionFirstBuildInstallsTheNewMinecraftKindsFirstTouches() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = createProject(owner, accounts().createOrg(owner), "minecraft", "minecraft");
		assertThat(owner.client().put(kindPath(projectId, "player"), enablePreset("minecraft", 0)).status())
			.isEqualTo(200);
		long timestamp = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, "player", "network.join", "first-player", timestamp,
			timestamp, "{\"join_host\":\"first.example\"}");

		assertThat(buildService.runBatch(ActorBuildService.KINDS_PER_RUN))
			.filteredOn((result) -> result.projectId().equals(projectId) && result.kind().equals("player"))
			.singleElement().satisfies((result) -> assertThat(result.publishedRevision()).isEqualTo(1));
		assertThat(client.queryAll("""
			SELECT count() AS touches FROM actor_first_touch
			WHERE project_id = {projectId:UUID} AND actor_kind = 'player' AND dimension = 'join_host'
			""", Map.of("projectId", projectId.toString())).getFirst().getLong("touches")).isPositive();
	}

	@Test
	@Disabled("bug: E06")
	void regressionPublishedActivityEditUpdatesAndBackfillsTheDailyGate() throws Exception {
		Account owner = accounts().signUp();
		UUID projectId = createProject(owner, accounts().createOrg(owner), "web", "generic");
		String path = kindPath(projectId, "reader");
		assertThat(owner.client().put(path, putRules(READER_RULES, 0)).status()).isEqualTo(200);
		long timestamp = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli();
		ActorFixtures.insertEvent(client, projectId, "reader", "web.interaction", "before-edit", timestamp, timestamp, "{}");
		String changed = READER_RULES.replace("[\"page_view\"]", "[\"page_view\",\"web.interaction\"]");
		assertThat(owner.client().put(path, putRules(changed, 1)).status()).isEqualTo(200);

		assertThat(buildService.runBatch(ActorBuildService.KINDS_PER_RUN))
			.filteredOn((result) -> result.projectId().equals(projectId) && result.kind().equals("reader"))
			.singleElement().satisfies((result) -> assertThat(result.publishedRevision()).isEqualTo(1));
		ActorFixtures.insertEvent(client, projectId, "reader", "web.interaction", "after-edit", timestamp + 1000,
			timestamp + 1000, "{}");

		assertThat(client.queryAll("""
			SELECT DISTINCT actor_id FROM actor_day
			WHERE project_id = {projectId:UUID} AND actor_kind = 'reader' AND event_name = 'web.interaction'
			""", Map.of("projectId", projectId.toString())))
			.extracting((row) -> row.getString("actor_id")).containsExactlyInAnyOrder("before-edit", "after-edit");
	}

	private static String kindsPath(UUID projectId) {
		return "/api/v1/projects/" + projectId + "/actor-kinds";
	}

	private static String kindPath(UUID projectId, String kind) {
		return kindsPath(projectId) + "/" + kind;
	}

	private static String presetsPath(UUID projectId) {
		return "/api/v1/projects/" + projectId + "/actor-presets";
	}

	private static String enablePreset(String preset, long expectedRevision) {
		return "{\"expectedRevision\":" + expectedRevision + ",\"preset\":\"" + preset + "\"}";
	}

	private static String putRules(String rulesJson, long expectedRevision) {
		return "{\"expectedRevision\":" + expectedRevision + ",\"rules\":" + rulesJson + "}";
	}

	private static List<String> presetIds(Reply reply) {
		List<String> ids = new ArrayList<>();
		reply.body().forEach((preset) -> ids.add(preset.get("preset").asString()));
		return ids;
	}

	private UUID createProject(Account owner, UUID orgId, String slug, String type) throws Exception {
		Reply reply = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"" + slug + "\",\"slug\":\"" + slug + "\",\"type\":\"" + type + "\"}");
		assertThat(reply.status()).isEqualTo(201);
		return UUID.fromString(reply.body().get("id").asString());
	}

	private static JsonNode onlyKind(Reply listing) {
		assertThat(listing.body()).hasSize(1);
		return listing.body().get(0);
	}

	private static JsonNode kindNamed(Reply listing, String kind) {
		for (JsonNode candidate : listing.body()) {
			if (candidate.get("kind").asString().equals(kind)) {
				return candidate;
			}
		}
		throw new AssertionError("No kind " + kind + " in listing");
	}

	@Test
	void everyNewProjectHasTheGenericKindEnabledAtRevisionOne() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID generic = createProject(owner, orgId, "generic", "generic");
		UUID minecraft = createProject(owner, orgId, "minecraft", "minecraft");

		for (UUID projectId : List.of(generic, minecraft)) {
			Reply listing = owner.client().get(kindsPath(projectId));
			JsonNode kind = onlyKind(listing);
			assertThat(kind.get("kind").asString()).isEqualTo("actor");
			assertThat(kind.get("revision").asLong()).isEqualTo(1);
			assertThat(kind.get("pending").asBoolean()).isFalse();
			assertThat(kind.get("receiptUntil").isNull()).isTrue();
		}
		JsonNode genericPreset = owner.client().get(presetsPath(generic)).body().get(0).get("rules");
		assertThat(onlyKind(owner.client().get(kindsPath(generic))).get("rules")).isEqualTo(genericPreset);
	}

	@Test
	void presetsFollowTheProjectType() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID generic = createProject(owner, orgId, "generic", "generic");
		UUID minecraft = createProject(owner, orgId, "minecraft", "minecraft");

		assertThat(presetIds(owner.client().get(presetsPath(generic)))).containsExactly("generic", "web");
		assertThat(presetIds(owner.client().get(presetsPath(minecraft)))).containsExactly("minecraft");
	}

	@Test
	void enablingAPresetCreatesTheKindAtRevisionOne() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");

		Reply created = owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0));
		assertThat(created.status()).isEqualTo(200);
		assertThat(created.body().get("kind").asString()).isEqualTo("visitor");
		assertThat(created.body().get("revision").asLong()).isEqualTo(1);
		assertThat(created.body().get("pending").asBoolean()).isFalse();
		assertThat(created.body().get("rules").get("mode").asString()).isEqualTo("INACTIVITY");

		Reply listing = owner.client().get(kindsPath(projectId));
		assertThat(listing.body()).hasSize(2);
	}

	@Test
	void enablingAnEnabledKindConflicts() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");
		owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0));

		assertProblem(owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0)), 409,
			"version_conflict");
		assertProblem(owner.client().put(kindPath(projectId, "actor"), enablePreset("generic", 0)), 409,
			"version_conflict");
	}

	@Test
	void forbiddenPresetsAndMismatchedKindsAreRejected() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID generic = createProject(owner, orgId, "generic", "generic");
		UUID minecraft = createProject(owner, orgId, "minecraft", "minecraft");

		assertProblem(owner.client().put(kindPath(generic, "player"), enablePreset("minecraft", 0)), 400,
			"invalid_actor_kind");
		assertProblem(owner.client().put(kindPath(minecraft, "visitor"), enablePreset("web", 0)), 400,
			"invalid_actor_kind");
		assertProblem(owner.client().put(kindPath(generic, "player"), enablePreset("web", 0)), 400,
			"invalid_actor_kind");
	}

	@Test
	void requestNeedsExactlyOneOfPresetOrRules() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");

		assertProblem(owner.client().put(kindPath(projectId, "visitor"), "{\"expectedRevision\":0}"), 400,
			"invalid_actor_kind");
		assertProblem(owner.client().put(kindPath(projectId, "visitor"),
			"{\"expectedRevision\":0,\"preset\":\"web\",\"rules\":" + READER_RULES.replace("reader", "visitor") + "}"),
			400, "invalid_actor_kind");
		assertProblem(owner.client().put(kindPath(projectId, "visitor"), "{\"preset\":\"web\"}"), 400,
			"validation_failed");
		assertProblem(owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", -1)), 400,
			"validation_failed");
	}

	@Test
	void customRulesAreValidatedAgainstThePackCatalogue() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");

		Reply valid = owner.client().put(kindPath(projectId, "reader"), putRules(READER_RULES, 0));
		assertThat(valid.status()).isEqualTo(200);
		assertThat(valid.body().get("rules").get("activity").get(0).asString()).isEqualTo("page_view");

		String unknownField = READER_RULES.replace("\"acquisition\":[]", "\"acquisition\":[],\"bogus\":1");
		assertProblem(owner.client().put(kindPath(projectId, "reader2"), putRules(unknownField.replace("reader",
			"reader2"), 0)), 400, "invalid_actor_kind");
		String unknownEvent = READER_RULES.replace("page_view", "not_declared");
		assertProblem(owner.client().put(kindPath(projectId, "reader3"), putRules(unknownEvent.replace("reader",
			"reader3"), 0)), 400, "invalid_actor_kind");
		assertProblem(owner.client().put(kindPath(projectId, "other"), putRules(READER_RULES, 0)), 400,
			"invalid_actor_kind");
	}

	@Test
	void ingestRequirementsOfAPresetCannotBeWeakened() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");

		assertProblem(owner.client().put(kindPath(projectId, "visitor"), putRules(VISITOR_OTHER_IDENTITY_RULES, 0)),
			400, "invalid_actor_kind");
		Reply activityOnly = owner.client().put(kindPath(projectId, "visitor"),
			putRules(VISITOR_ACTIVITY_ONLY_RULES, 0));
		assertThat(activityOnly.status()).isEqualTo(200);
		assertThat(activityOnly.body().get("rules").get("activity")).hasSize(1);
	}

	@Test
	void pendingEditLeavesThePublishedRulesUnchanged() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");
		owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0));

		Reply staged = owner.client().put(kindPath(projectId, "visitor"), putRules(VISITOR_ACTIVITY_ONLY_RULES, 1));
		assertThat(staged.status()).isEqualTo(200);
		assertThat(staged.body().get("revision").asLong()).isEqualTo(2);
		assertThat(staged.body().get("pending").asBoolean()).isTrue();
		assertThat(staged.body().get("rules").get("activity")).hasSize(3);

		JsonNode published = kindNamed(owner.client().get(kindsPath(projectId)), "visitor");
		assertThat(published.get("pending").asBoolean()).isTrue();
		assertThat(published.get("rules").get("activity")).hasSize(3);

		assertProblem(owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 1)), 409,
			"version_conflict");
		assertProblem(owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 2)), 409,
			"version_conflict");
	}

	@Test
	void simultaneousEnablesLetExactlyOneWin() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");

		List<Integer> statuses = raceWrites(owner, kindPath(projectId, "visitor"), enablePreset("web", 0), 8);

		assertThat(statuses.stream().filter((status) -> status == 200)).hasSize(1);
		assertThat(statuses.stream().filter((status) -> status == 409)).hasSize(7);
	}

	@Test
	void simultaneousStagesLetExactlyOneWin() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");
		owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0));

		List<Integer> statuses = raceWrites(owner, kindPath(projectId, "visitor"), enablePreset("web", 1), 8);

		assertThat(statuses.stream().filter((status) -> status == 200)).hasSize(1);
		assertThat(statuses.stream().filter((status) -> status == 409)).hasSize(7);
	}

	@Test
	void scopedAccessHidesWritesFromPeopleWhoMayNotChangeSettings() throws Exception {
		Account owner = accounts().signUp();
		Account admin = accounts().signUp();
		Account viewer = accounts().signUp();
		Account editor = accounts().signUp();
		Account outsider = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		accounts().addOrgMember(orgId, admin, "ADMIN");
		accounts().addOrgMember(orgId, viewer, "MEMBER");
		accounts().addOrgMember(orgId, editor, "MEMBER");
		UUID projectId = createProject(owner, orgId, "web", "generic");
		ProjectFixtures.addProjectMember(jdbcTemplate, projectId, orgId, viewer, "VIEWER");
		ProjectFixtures.addProjectMember(jdbcTemplate, projectId, orgId, editor, "EDITOR");

		assertThat(viewer.client().get(kindsPath(projectId)).status()).isEqualTo(200);
		assertProblem(viewer.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0)), 403, "forbidden");
		assertProblem(editor.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0)), 403, "forbidden");
		assertProblem(outsider.client().get(kindsPath(projectId)), 404, "project_not_found");
		assertProblem(outsider.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0)), 404,
			"project_not_found");
		assertThat(admin.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0)).status())
			.isEqualTo(200);
	}

	@Test
	void archivedProjectsStayReadableButRefuseWrites() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID projectId = createProject(owner, orgId, "web", "generic");
		assertThat(owner.client().post("/api/v1/projects/" + projectId + "/archive", "{}").status()).isEqualTo(200);

		assertProblem(owner.client().put(kindPath(projectId, "visitor"), enablePreset("web", 0)), 409,
			"project_archived");
		assertThat(owner.client().get(kindsPath(projectId)).status()).isEqualTo(200);
	}

	/**
	 * Sends the same PUT from several threads at once, released together, and returns each status.
	 */
	private static List<Integer> raceWrites(Account account, String path, String json, int count) throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(count);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<Integer>> futures = new ArrayList<>();
			for (int index = 0; index < count; index++) {
				futures.add(executor.submit(() -> {
					start.await();
					return account.client().put(path, json).status();
				}));
			}
			start.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> future : futures) {
				statuses.add(future.get());
			}
			return statuses;
		} finally {
			executor.shutdownNow();
		}
	}
}
