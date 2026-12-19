package cc.fascinated.prism.minecraft.update;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class HttpUpdateFetcherTest {

	private static final String BACKEND_BODY = "{\"manifestUrl\":\"https://updates.example/manifest.json\",\"signatureUrl\":\"https://updates.example/manifest.json.sig\"}";
	private static final String BACKEND_PATH = "/v1/plugins/minecraft/update";

	private HttpServer server;

	@BeforeEach
	void startServer() throws IOException {
		server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		server.createContext(BACKEND_PATH, (exchange) -> {
			byte[] body = BACKEND_BODY.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.createContext("/redirect", (exchange) -> {
			exchange.getResponseHeaders().add("Location", "http://localhost:" + server.getAddress().getPort() + BACKEND_PATH);
			exchange.sendResponseHeaders(302, -1);
			exchange.close();
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	@Test
	void testFetchesBackendEndpointOverPlainHttp() throws IOException {
		Optional<byte[]> body = new HttpUpdateFetcher().getBytes(backendUri(BACKEND_PATH), 1024);

		Assertions.assertEquals(BACKEND_BODY, new String(body.orElseThrow(), StandardCharsets.UTF_8));
	}

	@Test
	void testRefusesRedirectToAnotherHost() {
		Assertions.assertThrows(IOException.class, () -> new HttpUpdateFetcher().getBytes(backendUri("/redirect"), 1024));
	}

	private URI backendUri(String path) {
		return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
	}
}
