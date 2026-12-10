package cc.fascinated.prism.tenancy.project.icon;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.platform.storage.ObjectStorage;
import cc.fascinated.prism.support.AccountFixtures;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.BrowserClient.BinaryReply;
import cc.fascinated.prism.support.BrowserClient.Reply;
import cc.fascinated.prism.support.IconFixtures;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

class ProjectIconEndpointTests extends IntegrationTestBase {

	@LocalServerPort
	private int port;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private ObjectStorage objectStorage;
	@Autowired
	private IconProperties iconProperties;

	private AccountFixtures accounts;
	private Account owner;
	private UUID orgId;
	private UUID projectId;

	@BeforeEach
	void resetState() throws Exception {
		accounts = new AccountFixtures(port, jdbcTemplate, passwordEncoder);
		accounts.reset();
		owner = accounts.signUp();
		orgId = accounts.createOrg(owner);
		Reply created = owner.client().post("/api/v1/orgs/" + orgId + "/projects",
			"{\"name\":\"Web\",\"slug\":\"web\"}");
		projectId = UUID.fromString(created.body().get("id").asString());
	}

	private String iconPath() {
		return "/api/v1/projects/" + projectId + "/icon";
	}

	private String objectKey() {
		return "project-icons/" + projectId + ".webp";
	}

	private Reply upload(Account actor, String filename, String contentType, byte[] content) throws Exception {
		return actor.client().putFile(iconPath(), "file", filename, contentType, content);
	}

	private static void assertProblem(Reply reply, int status, String code) {
		assertThat(reply.status()).isEqualTo(status);
		assertThat(reply.body().get("code").asString()).isEqualTo(code);
	}

	private Account memberWithRole(String role) throws Exception {
		Account member = accounts.signUp();
		accounts.addOrgMember(orgId, member, "MEMBER");
		jdbcTemplate.update("INSERT INTO project_members (project_id, org_id, user_id, role) VALUES (?, ?, ?, ?)",
			projectId, orgId, member.id(), role);
		return member;
	}

	private void assertStoredIconIs256Square() throws Exception {
		byte[] stored = objectStorage.get(objectKey()).orElseThrow().content();
		BufferedImage image = ImageIO.read(new ByteArrayInputStream(stored));
		assertThat(image.getWidth()).isEqualTo(256);
		assertThat(image.getHeight()).isEqualTo(256);
	}

	@Test
	void uploadsPngJpegAndWebpAsA256PngAndExposesTheVersion() throws Exception {
		assertThat(owner.client().get("/api/v1/projects/" + projectId).body().get("iconUpdatedAt").isNull()).isTrue();

		Reply png = upload(owner, "icon.png", "image/png", IconFixtures.png(640, 480));
		assertThat(png.status()).isEqualTo(200);
		assertThat(png.body().get("iconUpdatedAt").isNull()).isFalse();
		assertStoredIconIs256Square();

		assertThat(upload(owner, "icon.jpg", "image/jpeg", IconFixtures.jpeg(300, 300)).status()).isEqualTo(200);
		assertStoredIconIs256Square();
		assertThat(upload(owner, "icon.webp", "image/webp", IconFixtures.webp()).status()).isEqualTo(200);
		assertStoredIconIs256Square();

		Reply project = owner.client().get("/api/v1/projects/" + projectId);
		assertThat(project.body().get("iconUpdatedAt").isNull()).isFalse();
		assertThat(owner.client().get("/api/v1/orgs/" + orgId + "/projects").body().get(0).get("iconUpdatedAt")
			.isNull()).isFalse();
	}

	@Test
	void rejectsFilesThatAreNotPngJpegOrWebpWhateverTheyAreCalled() throws Exception {
		assertProblem(upload(owner, "icon.png", "image/png", IconFixtures.image("gif", 20, 20)), 400,
			"invalid_icon");
		assertProblem(upload(owner, "icon.png", "image/png", "just text".getBytes(StandardCharsets.UTF_8)), 400,
			"invalid_icon");
		assertProblem(upload(owner, "icon.png", "image/png", IconFixtures.png(4097, 10)), 400, "invalid_icon");
		assertThat(objectStorage.get(objectKey())).isEmpty();
		assertThat(owner.client().get("/api/v1/projects/" + projectId).body().get("iconUpdatedAt").isNull()).isTrue();
	}

	@Test
	void rejectsTooLargeUploads() throws Exception {
		assertProblem(upload(owner, "icon.png", "image/png", new byte[(int) iconProperties.maxUploadSize().toBytes() + 1]), 413,
			"icon_too_large");
	}

	@Test
	void onlyProjectAdminsChangeTheIconAndViewersRead() throws Exception {
		Account editor = memberWithRole("EDITOR");
		Account viewer = memberWithRole("VIEWER");
		assertThat(upload(owner, "icon.png", "image/png", IconFixtures.png(64, 64)).status()).isEqualTo(200);

		assertProblem(upload(editor, "icon.png", "image/png", IconFixtures.png(64, 64)), 403, "forbidden");
		assertProblem(viewer.client().delete(iconPath()), 403, "forbidden");
		assertThat(upload(accounts.signUp(), "icon.png", "image/png", IconFixtures.png(64, 64)).status())
			.isEqualTo(404);

		BinaryReply read = viewer.client().getBinary(iconPath());
		assertThat(read.status()).isEqualTo(200);
		assertThat(read.headers().firstValue("Content-Type")).contains("image/webp");
		assertThat(accounts.signUp().client().getBinary(iconPath()).status()).isEqualTo(404);
	}

	@Test
	void archivedProjectsRefuseChangesButStillServeTheIcon() throws Exception {
		assertThat(upload(owner, "icon.png", "image/png", IconFixtures.png(64, 64)).status()).isEqualTo(200);
		assertThat(owner.client().post("/api/v1/projects/" + projectId + "/archive", "{}").status()).isEqualTo(200);

		assertProblem(upload(owner, "icon.png", "image/png", IconFixtures.png(64, 64)), 409, "project_archived");
		assertProblem(owner.client().delete(iconPath()), 409, "project_archived");
		assertThat(owner.client().getBinary(iconPath()).status()).isEqualTo(200);
	}

	@Test
	void servesTheIconWithCachingHeadersAndAnswers304() throws Exception {
		assertProblem(owner.client().get(iconPath()), 404, "icon_not_found");
		upload(owner, "icon.png", "image/png", IconFixtures.png(64, 64));

		BinaryReply first = owner.client().getBinary(iconPath());
		assertThat(first.status()).isEqualTo(200);
		assertThat(first.headers().firstValue("Content-Type")).contains("image/webp");
		String cacheControl = first.headers().firstValue("Cache-Control").orElseThrow();
		assertThat(cacheControl).contains("private", "max-age=0", "must-revalidate");
		String etag = first.headers().firstValue("ETag").orElseThrow();
		assertThat(ImageIO.read(new ByteArrayInputStream(first.body())).getWidth()).isEqualTo(256);

		BinaryReply cached = owner.client().getBinary(iconPath(), "If-None-Match", etag);
		assertThat(cached.status()).isEqualTo(304);
		assertThat(cached.body()).isEmpty();

		upload(owner, "icon.png", "image/png", IconFixtures.png(128, 128));
		BinaryReply replaced = owner.client().getBinary(iconPath(), "If-None-Match", etag);
		assertThat(replaced.status()).isEqualTo(200);
		assertThat(replaced.headers().firstValue("ETag").orElseThrow()).isNotEqualTo(etag);
	}

	@Test
	void replacingAndRemovingTheIcon() throws Exception {
		upload(owner, "icon.png", "image/png", IconFixtures.png(64, 64));
		byte[] firstStored = objectStorage.get(objectKey()).orElseThrow().content();
		upload(owner, "icon.png", "image/png", IconFixtures.jpeg(200, 100));
		assertThat(objectStorage.get(objectKey()).orElseThrow().content()).isNotEqualTo(firstStored);

		assertThat(owner.client().delete(iconPath()).status()).isEqualTo(204);
		assertThat(objectStorage.get(objectKey())).isEmpty();
		assertThat(owner.client().get("/api/v1/projects/" + projectId).body().get("iconUpdatedAt").isNull()).isTrue();
		assertProblem(owner.client().get(iconPath()), 404, "icon_not_found");
		assertThat(owner.client().delete(iconPath()).status()).isEqualTo(204);
	}
}
