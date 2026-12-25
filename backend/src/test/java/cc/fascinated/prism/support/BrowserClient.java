package cc.fascinated.prism.support;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import tools.jackson.databind.JsonNode;

/**
 * A minimal browser stand-in for API tests: it keeps cookies and, like the SPA, echoes the {@code XSRF-TOKEN}
 * cookie back as {@code X-XSRF-TOKEN} on state-changing calls unless told not to.
 */
public final class BrowserClient {

	/**
	 * A response with its parsed JSON body (null when empty).
	 */
	public record Reply(int status, String contentType, String retryAfter, JsonNode body) {
	}

	/**
	 * A response whose body is kept as raw bytes, for non-JSON payloads such as images.
	 */
	public record BinaryReply(int status, java.net.http.HttpHeaders headers, byte[] body) {
	}

	private final String baseUrl;
	private final CookieManager cookies = new CookieManager();
	private final java.util.Map<String, String> extraHeaders = new java.util.HashMap<>();
	private java.util.List<String> lastSetCookieHeaders = java.util.List.of();
	private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();

	public BrowserClient(int port) {
		this.baseUrl = "http://localhost:" + port;
	}

	/**
	 * Sends the given header on every following request.
	 */
	public BrowserClient withHeader(String name, String value) {
		extraHeaders.put(name, value);
		return this;
	}

	public Reply get(String path) throws Exception {
		return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET());
	}

	public Reply post(String path, String json) throws Exception {
		return post(path, json, true);
	}

	public Reply post(String path, String json, boolean withCsrf) throws Exception {
		return sendWithBody("POST", path, json, withCsrf);
	}

	public Reply patch(String path, String json) throws Exception {
		return patch(path, json, true);
	}

	public Reply patch(String path, String json, boolean withCsrf) throws Exception {
		return sendWithBody("PATCH", path, json, withCsrf);
	}

	public Reply put(String path, String json) throws Exception {
		return sendWithBody("PUT", path, json, true);
	}

	public Reply delete(String path) throws Exception {
		return delete(path, true);
	}

	public Reply deleteWithBody(String path, String json) throws Exception {
		return sendWithBody("DELETE", path, json, true);
	}

	public Reply delete(String path, boolean withCsrf) throws Exception {
		return sendWithBody("DELETE", path, null, withCsrf);
	}

	/**
	 * Fetches a binary resource, optionally with extra request headers given as name/value pairs.
	 */
	public BinaryReply getBinary(String path, String... headerPairs) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).GET();
		for (int i = 0; i < headerPairs.length; i += 2) {
			builder.header(headerPairs[i], headerPairs[i + 1]);
		}
		extraHeaders.forEach(builder::header);
		HttpResponse<byte[]> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
		return new BinaryReply(response.statusCode(), response.headers(), response.body());
	}

	/**
	 * Uploads one file as a {@code multipart/form-data} PUT, echoing the CSRF token like the SPA does.
	 */
	public Reply putFile(String path, String field, String filename, String contentType, byte[] content)
		throws Exception {
		String boundary = "prism-" + java.util.UUID.randomUUID();
		java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + field + "\"; filename=\""
			+ filename + "\"\r\nContent-Type: " + contentType + "\r\n\r\n")
			.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		body.write(content);
		body.write(("\r\n--" + boundary + "--\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
			.header("Content-Type", "multipart/form-data; boundary=" + boundary)
			.PUT(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
		String token = cookie("XSRF-TOKEN");
		if (token != null) {
			builder.header("X-XSRF-TOKEN", token);
		}
		return send(builder);
	}

	private Reply sendWithBody(String method, String path, String json, boolean withCsrf) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
			.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
		if (json != null) {
			builder.header("Content-Type", "application/json");
		}
		String token = cookie("XSRF-TOKEN");
		if (withCsrf && token != null) {
			builder.header("X-XSRF-TOKEN", token);
		}
		return send(builder);
	}

	public String cookie(String name) {
		return cookies.getCookieStore().getCookies().stream().filter((cookie) -> cookie.getName().equals(name))
			.map(HttpCookie::getValue).findFirst().orElse(null);
	}

	/**
	 * The last {@code Set-Cookie} header for the named cookie in the most recent response, with its attributes such as
	 * {@code Max-Age}, or null when that response did not set it. The last header is the one a browser keeps when a
	 * response sets the same cookie twice.
	 */
	public String lastSetCookie(String name) {
		return lastSetCookieHeaders.stream().filter((header) -> header.startsWith(name + "="))
			.reduce((first, last) -> last).orElse(null);
	}

	private Reply send(HttpRequest.Builder builder) throws Exception {
		extraHeaders.forEach(builder::header);
		HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
		lastSetCookieHeaders = response.headers().allValues("Set-Cookie");
		String text = response.body();
		return new Reply(response.statusCode(), response.headers().firstValue("Content-Type").orElse(""),
			response.headers().firstValue("Retry-After").orElse(null),
			text.isBlank() ? null : TestJson.MAPPER.readTree(text));
	}
}
