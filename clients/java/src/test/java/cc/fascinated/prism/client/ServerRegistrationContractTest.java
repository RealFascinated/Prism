package cc.fascinated.prism.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the registration request the client sends against the path and body schema in the backend's OpenAPI spec,
 * so a change on either side fails the build instead of silently breaking registration.
 */
class ServerRegistrationContractTest {

	private static final File SPEC = new File("../../backend/openapi.json");

	private final ObjectMapper objectMapper = new ObjectMapper();
	private final AtomicReference<String> receivedMethod = new AtomicReference<>();
	private final AtomicReference<String> receivedPath = new AtomicReference<>();
	private final AtomicReference<JsonNode> receivedBody = new AtomicReference<>();
	private final AtomicReference<String> receivedAuthorization = new AtomicReference<>();
	private final List<PrismClient> clients = new ArrayList<>();
	private HttpServer server;

	@BeforeEach
	void startServer() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", (exchange) -> {
			receivedMethod.set(exchange.getRequestMethod());
			receivedPath.set(exchange.getRequestURI().getPath());
			receivedAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
			receivedBody.set(objectMapper.readTree(exchange.getRequestBody().readAllBytes()));
			exchange.sendResponseHeaders(204, -1);
			exchange.close();
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		clients.forEach(PrismClient::close);
		server.stop(0);
	}

	@Test
	void registrationMatchesTheSpecPathMethodAndBody() throws Exception {
		JsonNode spec = objectMapper.readTree(SPEC);
		String specPath = "/api/v1/servers/{serverId}/registration";
		JsonNode operation = spec.get("paths").get(specPath).get("put");
		assertTrue(operation != null, "the spec has no PUT " + specPath);

		JsonNode requestSchema = spec.get("components").get("schemas").get("MinecraftServerRequest");
		Set<String> properties = fieldNames(requestSchema.get("properties"));
		Set<String> required = new HashSet<>();
		requestSchema.get("required").forEach((name) -> required.add(name.asText()));

		PrismClient client = PrismClient.builder()
			.baseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/api")
			.apiKey("secret-key")
			.build();
		clients.add(client);
		ServerIdentity identity = ServerIdentity.generate();
		UUID proxyId = UUID.randomUUID();
		client.registerServer(new ServerRegistration(identity, "lobby-1", "paper", "1.2.3", "1.21",
			new ServerRegistration.Proxy(proxyId, "lobby-1")))
			.get(5, TimeUnit.SECONDS);

		assertEquals("PUT", receivedMethod.get());
		assertEquals(specPath.replace("{serverId}", identity.id().toString()), receivedPath.get());
		assertEquals("Bearer secret-key", receivedAuthorization.get());
		JsonNode body = receivedBody.get();
		Set<String> sentFields = fieldNames(body);
		assertTrue(properties.containsAll(sentFields), "fields not in the spec: " + sentFields);
		assertTrue(sentFields.containsAll(required), "required fields missing: " + required);
		assertEquals(proxyId.toString(), body.get("proxy").get("id").asText());
		assertEquals("lobby-1", body.get("proxy").get("backend").asText());

		client.registerServer(new ServerRegistration(identity, "lobby-1", "paper", "1.2.3", "1.21", null))
			.get(5, TimeUnit.SECONDS);
		assertEquals(body.get("instance_id"), receivedBody.get().get("instance_id"), "one process sends one instance ID");

		JsonNode unlinked = receivedBody.get();
		assertTrue(!unlinked.has("proxy"), "an unlinked registration must omit the proxy");
	}

	private static Set<String> fieldNames(JsonNode objectNode) {
		Set<String> names = new HashSet<>();
		objectNode.fieldNames().forEachRemaining(names::add);
		return names;
	}
}
