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
		assertProblem(outsider.client().get(path), 404, "project_not_found");
	}
}
