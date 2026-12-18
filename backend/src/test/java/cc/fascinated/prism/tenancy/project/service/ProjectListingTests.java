package cc.fascinated.prism.tenancy.project.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ProjectListingTests extends IntegrationTestBase {

	@Autowired
	private ProjectService projectService;

	private List<UUID> listed(Account account) {
		return projectService.listAccessibleProjects(account.id()).stream()
			.map((accessible) -> accessible.listing().project().getId()).toList();
	}

	@Test
	void everyoneSeesExactlyTheProjectsTheirRoleReaches() throws Exception {
		accounts().reset();
		Account owner = accounts().signUp();
		UUID orgId = accounts().createOrg(owner);
		UUID assigned = ProjectFixtures.createProject(owner, orgId, "assigned");
		UUID other = ProjectFixtures.createProject(owner, orgId, "other");
		Account member = accounts().signUp();
		accounts().addOrgMember(orgId, member, "MEMBER");
		ProjectFixtures.addProjectMember(jdbcTemplate, assigned, orgId, member, "VIEWER");
		Account unassigned = accounts().signUp();
		accounts().addOrgMember(orgId, unassigned, "MEMBER");
		Account outsider = accounts().signUp();
		Account instanceAdmin = accounts().signUpAdmin();

		assertThat(listed(owner)).containsExactlyInAnyOrder(assigned, other);
		assertThat(listed(member)).containsExactly(assigned);
		assertThat(listed(unassigned)).isEmpty();
		assertThat(listed(outsider)).isEmpty();
		assertThat(listed(instanceAdmin)).doesNotContain(assigned, other).hasSize(1);
	}
}
