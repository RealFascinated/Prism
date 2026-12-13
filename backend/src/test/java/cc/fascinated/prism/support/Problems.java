package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.BrowserClient.Reply;

/**
 * Asserts the shape of an API reply in tests, so every endpoint test checks status and error code the same way.
 */
public final class Problems {

	/**
	 * Asserts a reply is a problem response with the given status and stable error code.
	 *
	 * @param reply the reply to check
	 * @param status the expected HTTP status
	 * @param code the expected problem {@code code}
	 */
	public static void assertProblem(Reply reply, int status, String code) {
		assertThat(reply.status()).isEqualTo(status);
		assertThat(reply.contentType()).startsWith("application/problem+json");
		assertThat(reply.body().get("code").asString()).isEqualTo(code);
	}

	/**
	 * Asserts an MCP reply is a problem response with the given status, error code and {@code WWW-Authenticate} header.
	 *
	 * @param reply the reply to check
	 * @param status the expected HTTP status
	 * @param code the expected problem {@code code}
	 * @param wwwAuthenticate the expected {@code WWW-Authenticate} header value
	 */
	public static void assertProblem(McpTestClient.Reply reply, int status, String code, String wwwAuthenticate) {
		assertThat(reply.status()).isEqualTo(status);
		assertThat(reply.contentType()).startsWith("application/problem+json");
		assertThat(reply.wwwAuthenticate()).isEqualTo(wwwAuthenticate);
		assertThat(reply.json().get("code").asString()).isEqualTo(code);
	}
}
