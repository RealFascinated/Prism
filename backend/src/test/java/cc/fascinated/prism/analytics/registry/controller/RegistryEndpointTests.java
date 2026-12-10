package cc.fascinated.prism.analytics.registry.controller;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.registry.service.PropertyRegistryService;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.EventFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.JsonNode;

/**
 * The registry endpoints over events that went in through the real ingest endpoint and were scanned by the real
 * refresh.
 */
class RegistryEndpointTests extends IntegrationTestBase {

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private PropertyRegistryService registryService;

	private AccountFixtures accounts;
	private Account owner;
	private Account outsider;
	private UUID projectId;

	@BeforeEach
	void seed() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		outsider = accounts.signUp();
		UUID orgId = accounts.createOrg(owner);
		projectId = createProject(orgId, "web");
		ingest(projectId,
			event("purchase", "\"region\":\"eu\",\"items\":2,\"paid\":true"),
			event("purchase", "\"region\":\"us\",\"items\":4"),
			event("page_view", "\"path\":\"/home\",\"items\":\"many\""),
			event("login", ""));
	}

	private UUID createProject(UUID orgId, String slug) throws Exception {
		Reply reply = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Web\",\"slug\":\"" + slug + "\"}");
		return UUID.fromString(reply.body().get("id").asString());
	}

	private void ingest(UUID target, String... events) throws Exception {
		EventFixtures.ingest(port, jdbcTemplate, target, events);
	}

	private static String event(String name, String properties) {
		return "{\"event_name\":\"" + name + "\",\"timestamp\":\"" + Instant.now() + "\",\"properties\":{" + properties
			+ "}}";
	}

	private JsonNode get(String path) throws Exception {
		Reply reply = owner.client().get("/api/v1/projects/" + projectId + path);
		assertThat(reply.status()).as(String.valueOf(reply.body())).isEqualTo(200);
		return reply.body();
	}

	private static List<String> texts(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		for (JsonNode element : array) {
			values.add(element.get(field).asString());
		}
		return values;
	}

	@Test
	void listsNothingBeforeTheFirstRefresh() throws Exception {
		assertThat(get("/event-names")).isEmpty();
		assertThat(get("/properties")).isEmpty();
	}

	@Test
	void listsEventNamesAfterARefresh() throws Exception {
		registryService.refreshProject(projectId);
		assertThat(texts(get("/event-names"), "name")).containsExactly("login", "page_view", "purchase");
		assertThat(texts(get("/event-names?prefix=pu"), "name")).containsExactly("purchase");
		assertThat(texts(get("/event-names?prefix=PAGE_"), "name")).containsExactly("page_view");
		assertThat(get("/event-names?prefix=%25")).isEmpty();
		assertThat(texts(get("/event-names?limit=2"), "name")).containsExactly("login", "page_view");
		assertThat(get("/event-names").get(0).get("firstSeen").isString()).isTrue();
	}

	@Test
	void listsPropertyKeysWithTheirTypes() throws Exception {
		registryService.refreshProject(projectId);
		JsonNode all = get("/properties");
		assertThat(texts(all, "key")).containsExactly("items", "path", "items", "paid", "region");
		JsonNode purchaseItems = null;
		JsonNode pageViewItems = null;
		for (JsonNode property : all) {
			if (property.get("key").asString().equals("items")) {
				if (property.get("eventName").asString().equals("purchase")) {
					purchaseItems = property;
				} else {
					pageViewItems = property;
				}
			}
		}
		assertThat(purchaseItems.get("types").get(0).asString()).isEqualTo("number");
		assertThat(pageViewItems.get("types").get(0).asString()).isEqualTo("string");

		JsonNode purchase = get("/properties?event_name=purchase");
		assertThat(texts(purchase, "key")).containsExactly("items", "paid", "region");
		assertThat(get("/properties?event_name=login")).isEmpty();
		assertThat(get("/properties?limit=1")).hasSize(1);
	}

	@Test
	void mergesTypesAndKeepsEarlierSightingsOnLaterRefreshes() throws Exception {
		registryService.refreshProject(projectId);
		Instant firstSeen = Instant.parse(get("/event-names?prefix=purchase").get(0).get("firstSeen").asString());
		ingest(projectId, event("purchase", "\"items\":\"three\",\"coupon\":\"x\""), event("refund", ""));
		registryService.refreshProject(projectId);
		assertThat(texts(get("/event-names"), "name")).containsExactly("login", "page_view", "purchase", "refund");
		assertThat(Instant.parse(get("/event-names?prefix=purchase").get(0).get("firstSeen").asString())).isEqualTo(firstSeen);
		JsonNode items = null;
		for (JsonNode property : get("/properties?event_name=purchase")) {
			if (property.get("key").asString().equals("items")) {
				items = property;
			}
		}
		assertThat(items.get("types")).hasSize(2);
		assertThat(texts(get("/properties?event_name=purchase"), "key")).contains("coupon");
	}

	@Test
	void refreshingAgainChangesNothing() throws Exception {
		registryService.refreshProject(projectId);
		JsonNode before = get("/properties");
		registryService.refreshProject(projectId);
		registryService.refreshAll();
		assertThat(get("/properties")).isEqualTo(before);
	}

	@Test
	void projectsDoNotSeeEachOthersRegistry() throws Exception {
		UUID otherProject = createProject(UUID.fromString(jdbcTemplate.queryForObject(
			"SELECT org_id::text FROM projects WHERE id = ?", String.class, projectId)), "app");
		ingest(otherProject, event("signup", "\"plan\":\"free\""));
		registryService.refreshAll();
		assertThat(texts(get("/event-names"), "name")).doesNotContain("signup");
		Reply other = owner.client().get("/api/v1/projects/" + otherProject + "/event-names");
		assertThat(texts(other.body(), "name")).containsExactly("signup");
	}

	@Test
	void checksAccessAndInput() throws Exception {
		assertThat(outsider.client().get("/api/v1/projects/" + projectId + "/event-names").status()).isEqualTo(404);
		assertThat(outsider.client().get("/api/v1/projects/" + projectId + "/properties").status()).isEqualTo(404);
		for (String query : List.of("/event-names?limit=0", "/event-names?limit=1001", "/properties?limit=0",
			"/event-names?prefix=" + "x".repeat(129))) {
			Reply reply = owner.client().get("/api/v1/projects/" + projectId + query);
			assertThat(reply.status()).as(query).isEqualTo(400);
			assertThat(reply.body().get("code").asString()).isEqualTo("invalid_query");
		}
	}
}
