package cc.fascinated.prism.platform.plugin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.plugin.config.PluginProperties;
import cc.fascinated.prism.platform.plugin.dto.PluginUpdateResponse;
import java.time.Instant;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class PluginUpdateServiceTests {

	private static final String MANIFEST_URL = "https://plugins.example.test/updates/paper/manifest.json";
	private static final String SHA256 = "a".repeat(64);
	private static final String SIGNATURE = "c2lnbmF0dXJl";
	private static final String VALID_VELOCITY = entry("0.1.6/prism-velocity-0.1.6.jar", SHA256, 20);
	private static final String VALID_BUNGEECORD = entry("0.1.6/prism-bungeecord-0.1.6.jar", SHA256, 30);

	private final RestClient.Builder restClientBuilder = RestClient.builder();
	private final MockRestServiceServer server = MockRestServiceServer.bindTo(restClientBuilder).build();
	private final PluginUpdateService service = new PluginUpdateService(
		new PluginProperties("https://plugins.example.test/", "updates", new PluginProperties.Minecraft("/paper/")),
		new PluginManifestClient(restClientBuilder.build(), JsonMapper.builder().build()));

	@Test
	void buildsDownloadUrlsFromManifestEntries() {
		server.expect(requestTo(MANIFEST_URL)).andRespond(withSuccess(
			manifest("1.0", entry("0.1.6/prism-paper-0.1.6.jar", SHA256, 10)), MediaType.APPLICATION_JSON));

		PluginUpdateResponse response = service.minecraftUpdate();

		assertThat(response.version()).isEqualTo("1.0");
		assertThat(response.releasedAt()).isEqualTo(Instant.parse("2026-12-19T10:00:00Z"));
		assertThat(response.platforms().paper().downloadUrl())
			.isEqualTo("https://plugins.example.test/updates/paper/0.1.6/prism-paper-0.1.6.jar");
		assertThat(response.platforms().paper().size()).isEqualTo(10);
		assertThat(response.platforms().paper().signature()).isEqualTo(SIGNATURE);
	}

	@ParameterizedTest
	@MethodSource("invalidManifests")
	void rejectsInvalidManifestWithBadGateway(String body) {
		server.expect(requestTo(MANIFEST_URL)).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

		assertBadGateway();
	}

	@Test
	void failsWhenS3ReturnsErrorStatus() {
		server.expect(requestTo(MANIFEST_URL)).andRespond(withServerError());

		assertBadGateway();
	}

	@Test
	void rejectsManifestLargerThanSizeCap() {
		String oversizedVersion = "1".repeat(256 * 1024);
		server.expect(requestTo(MANIFEST_URL)).andRespond(withSuccess(
			manifest(oversizedVersion, entry("0.1.6/prism-paper-0.1.6.jar", SHA256, 10)),
			MediaType.APPLICATION_JSON));

		assertBadGateway();
	}

	/**
	 * Cases that each break one manifest rule: an unsafe path, a malformed checksum, a zero size, a missing signature,
	 * an unknown platform, a missing platform and a body that is not JSON.
	 *
	 * @return the invalid manifest bodies
	 */
	static Stream<String> invalidManifests() {
		return Stream.of(
			manifest("1.0", entry("../escape.jar", SHA256, 10)),
			manifest("1.0", entry("/absolute.jar", SHA256, 10)),
			manifest("1.0", entry("0.1.6/prism-paper-0.1.6.jar", "not-a-sha", 10)),
			manifest("1.0", entry("0.1.6/prism-paper-0.1.6.jar", SHA256, 0)),
			manifest("1.0", "{\"file\":\"0.1.6/prism-paper-0.1.6.jar\",\"sha256\":\"" + SHA256
				+ "\",\"size\":10,\"signature\":\"\"}"),
			"{\"version\":\"1.0\",\"releasedAt\":\"2026-12-19T10:00:00Z\",\"platforms\":{\"paper\":"
				+ entry("0.1.6/prism-paper-0.1.6.jar", SHA256, 10) + ",\"velocity\":" + VALID_VELOCITY
				+ ",\"bungeecord\":" + VALID_BUNGEECORD + ",\"fabric\":" + VALID_VELOCITY + "}}",
			"{\"version\":\"1.0\",\"releasedAt\":\"2026-12-19T10:00:00Z\",\"platforms\":{\"paper\":"
				+ entry("0.1.6/prism-paper-0.1.6.jar", SHA256, 10) + "}}",
			"not json"
		);
	}

	private void assertBadGateway() {
		assertThatThrownBy(service::minecraftUpdate).isInstanceOfSatisfying(ApiException.class, (exception) -> {
			assertThat(exception.getStatus()).isEqualTo(HttpStatus.BAD_GATEWAY);
			assertThat(exception.getCode()).isEqualTo("plugin_manifest_unavailable");
		});
	}

	/**
	 * Builds a manifest whose paper entry is the given JSON and whose other two platforms are valid.
	 *
	 * @param version the release version
	 * @param paperEntry the paper entry as JSON
	 * @return the manifest JSON
	 */
	private static String manifest(String version, String paperEntry) {
		return "{\"version\":\"" + version + "\",\"releasedAt\":\"2026-12-19T10:00:00Z\",\"platforms\":{\"paper\":"
			+ paperEntry + ",\"velocity\":" + VALID_VELOCITY + ",\"bungeecord\":" + VALID_BUNGEECORD + "}}";
	}


	private static String entry(String file, String sha256, long size) {
		return "{\"file\":\"" + file + "\",\"sha256\":\"" + sha256 + "\",\"size\":" + size + ",\"signature\":\""
			+ SIGNATURE + "\"}";
	}
}
