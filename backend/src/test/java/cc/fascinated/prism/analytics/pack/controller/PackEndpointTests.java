package cc.fascinated.prism.analytics.pack.controller;

import static cc.fascinated.prism.support.Problems.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PackEndpointTests extends IntegrationTestBase {

	@BeforeEach
	void resetState() {
		accounts().reset();
	}

	@Test
	void listsTheProjectTypesToSignedInUsers() throws Exception {
		Account owner = accounts().signUp();

		Reply types = owner.client().get("/api/v1/project-types");

		assertThat(types.status()).isEqualTo(200);
		assertThat(types.body()).extracting((type) -> type.get("type").asString())
			.containsSubsequence("generic", "minecraft");
		assertThat(types.body().get(0).get("type").asString()).isEqualTo("generic");
		assertThat(types.body().get(1).get("label").asString()).isEqualTo("Minecraft");
	}

	@Test
	void returnsThePackOfTheStoredTypeAndHidesOtherProjects() throws Exception {
		Account owner = accounts().signUp();
		Account outsider = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Mc\",\"slug\":\"minecraft\",\"type\":\"minecraft\"}");
		UUID projectId = UUID.fromString(created.body().get("id").asString());
		String path = "/api/v1/projects/" + projectId + "/pack";

		Reply pack = owner.client().get(path);

		assertThat(pack.status()).isEqualTo(200);
		assertThat(pack.body().get("type").asString()).isEqualTo("minecraft");
		assertThat(pack.body().get("presets").get(0).get("id").asString()).isEqualTo("minecraft");
		assertThat(pack.body().get("events")).hasSize(10);
		assertThat(pack.body().get("metrics")).hasSize(11);
		assertProblem(outsider.client().get(path), 404, "project_not_found");
	}

	@Test
	void archivedProjectsKeepTheirPackReadable() throws Exception {
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Web\",\"slug\":\"web\"}");
		String projectPath = "/api/v1/projects/" + created.body().get("id").asString();
		assertThat(owner.client().post(projectPath + "/archive", null).status()).isEqualTo(200);

		Reply pack = owner.client().get(projectPath + "/pack");

		assertThat(pack.status()).isEqualTo(200);
		assertThat(pack.body().get("type").asString()).isEqualTo("generic");
		assertThat(pack.body().get("pages")).isEmpty();
	}
}
