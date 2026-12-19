package cc.fascinated.prism.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends requests to the ingest endpoint the way a client would, so tests share one place for the bearer key, the JSON
 * body and the CORS headers.
 */
public final class IngestClient {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();

	/**
	 * An ingest reply; {@code body} is null when the endpoint sent no content.
	 */
	public record Response(int status, String contentType, JsonNode body, HttpHeaders headers) {

		public Optional<String> header(String name) {
			return headers.firstValue(name);
		}
	}

	private final String url;
	private final HttpClient client = HttpClient.newHttpClient();

	public IngestClient(int port) {
		this.url = "http://localhost:" + port + "/api/v1/ingest";
	}

	/**
	 * Posts a JSON body, authenticating with a bearer key unless it is null.
	 *
	 * @param key the API key, or null to send none
	 * @param body the JSON batch
	 * @param extraHeaders extra request headers as name/value pairs
	 * @return the reply
	 */
	public Response post(String key, String body, String... extraHeaders) throws Exception {
		return send("POST", key, body.getBytes(StandardCharsets.UTF_8), extraHeaders);
	}

	/**
	 * Posts a batch holding one event, for tests that only need to know whether the key is accepted.
	 *
	 * @param key the API key
	 * @param eventName the name of the single event in the batch
	 * @return the reply
	 */
	public Response postSingleEvent(String key, String eventName) throws Exception {
		return post(key, "{\"batch_id\":\"" + UUID.randomUUID() + "\",\"sent_at\":\"" + Instant.now()
			+ "\",\"events\":[{\"event_name\":\"" + eventName + "\"}]}");
	}

	/**
	 * Sends a request of any method with a raw body, for gzip and oversize payloads.
	 *
	 * @param method the HTTP method
	 * @param key the API key, or null to send none
	 * @param body the raw request body
	 * @param extraHeaders extra request headers as name/value pairs
	 * @return the reply
	 */
	public Response send(String method, String key, byte[] body, String... extraHeaders) throws Exception {
		Response response = sendUnflushed(method, key, body, extraHeaders);
		SharedClickHouse.flushAsyncInserts();
		return response;
	}

	/**
	 * Like {@link #send}, without writing the metric points the request left in ClickHouse's async insert buffer, which is
	 * how the endpoint answers in production.
	 */
	public Response sendUnflushed(String method, String key, byte[] body, String... extraHeaders) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
			.method(method, HttpRequest.BodyPublishers.ofByteArray(body)).header("Content-Type", "application/json");
		if (key != null) {
			builder.header("Authorization", "Bearer " + key);
		}
		for (int i = 0; i < extraHeaders.length; i += 2) {
			builder.header(extraHeaders[i], extraHeaders[i + 1]);
		}
		return reply(client.send(builder.build(), HttpResponse.BodyHandlers.ofString()));
	}

	/**
	 * Asks whether a browser on the given origin may post, as the browser's own CORS preflight would.
	 *
	 * @param origin the origin the browser page would run on
	 * @return the reply, whose headers say whether the origin is allowed
	 */
	public Response preflight(String origin) throws Exception {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
			.method("OPTIONS", HttpRequest.BodyPublishers.noBody())
			.header("Origin", origin).header("Access-Control-Request-Method", "POST").build();
		return reply(client.send(request, HttpResponse.BodyHandlers.ofString()));
	}

	private static Response reply(HttpResponse<String> response) {
		String text = response.body();
		return new Response(response.statusCode(), response.headers().firstValue("Content-Type").orElse(""),
			text == null || text.isBlank() ? null : MAPPER.readTree(text), response.headers());
	}
}
