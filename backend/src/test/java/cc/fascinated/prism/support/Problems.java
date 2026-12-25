package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.BrowserClient.Reply;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;

/**
 * Asserts the shape of an API reply in tests, so every endpoint test checks status and error code the same way.
 */
public final class Problems {

	/**
	 * Asserts a call throws an {@link ApiException} with the given stable error code.
	 *
	 * @param action the call expected to throw
	 * @param code the expected {@code code} of the exception
	 */
	public static void assertApiError(ThrowingCallable action, String code) {
		assertThatThrownBy(action).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo(code));
	}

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
