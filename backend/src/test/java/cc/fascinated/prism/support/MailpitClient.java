package cc.fascinated.prism.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the emails the application sent from Mailpit's HTTP API, so tests assert on what actually went through SMTP.
 */
public final class MailpitClient {

	private static final JsonMapper MAPPER = JsonMapper.builder().build();
	private static final Pattern TOKEN = Pattern.compile("[?&]token=([\\w-]+)");

	/**
	 * A caught email.
	 *
	 * @param from the sender address
	 * @param subject the subject line
	 * @param text the plain-text part
	 * @param html the HTML part
	 */
	public record Mail(String from, String subject, String text, String html) {

		/**
		 * Returns the token of the first link in the text body that carries one.
		 */
		public String token() {
			Matcher matcher = TOKEN.matcher(text);
			if (!matcher.find()) {
				throw new IllegalStateException("No token link in: " + text);
			}
			return matcher.group(1);
		}
	}

	private final String baseUrl;
	private final HttpClient client = HttpClient.newHttpClient();

	public MailpitClient(String baseUrl) {
		this.baseUrl = baseUrl;
	}

	/**
	 * Lists every caught email sent to an address, oldest first.
	 */
	public List<Mail> mailsTo(String address) throws Exception {
		JsonNode messages = get("/api/v1/messages?limit=500").get("messages");
		List<Mail> found = new ArrayList<>();
		for (JsonNode summary : messages) {
			boolean toAddress = false;
			for (JsonNode recipient : summary.get("To")) {
				toAddress |= recipient.get("Address").asString().equalsIgnoreCase(address);
			}
			if (toAddress) {
				JsonNode full = get("/api/v1/message/" + summary.get("ID").asString());
				found.add(new Mail(full.get("From").get("Address").asString(), full.get("Subject").asString(),
					full.get("Text").asString(), full.get("HTML").asString()));
			}
		}
		return found.reversed();
	}

	/**
	 * Waits until at least the given number of emails reached the address.
	 *
	 * @throws AssertionError when they do not arrive in time
	 */
	public List<Mail> awaitMails(String address, int count) throws Exception {
		AtomicReference<List<Mail>> received = new AtomicReference<>();
		Await.untilAsserted(() -> {
			received.set(mailsTo(address));
			assertThat(received.get()).as("emails to %s", address).hasSizeGreaterThanOrEqualTo(count);
		});
		return received.get();
	}

	/**
	 * Gives the application time to send, then asserts that nothing reached the address.
	 *
	 * @param address the recipient address
	 * @param wait how long to wait before checking
	 * @throws AssertionError when an email arrived
	 */
	public void assertStaysEmpty(String address, Duration wait) throws Exception {
		Thread.sleep(wait.toMillis());
		assertThat(mailsTo(address)).as("emails to %s", address).isEmpty();
	}

	private JsonNode get(String path) throws Exception {
		HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET().build(),
			HttpResponse.BodyHandlers.ofString());
		return MAPPER.readTree(response.body());
	}
}
