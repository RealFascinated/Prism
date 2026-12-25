package cc.fascinated.prism.support;

import com.clickhouse.client.api.Client;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads the named actor cases of {@code clients/test-vectors/actors.json} and writes their events into ClickHouse, so
 * the query compiler is checked against the same hand-derived expectations as every other suite.
 */
public final class ActorVectors {

	private static final Path VECTORS = Path.of("../clients/test-vectors/actors.json");
	private static final JsonNode ROOT = load();

	/**
	 * Reads a project ID by the name the vector file gives it.
	 *
	 * @param name the project name in the vector file, such as {@code alpha}
	 * @return the project ID
	 */
	public static UUID project(String name) {
		return UUID.fromString(ROOT.get("projects").get(name).asString());
	}

	/**
	 * Finds one case of a section of the vector file by its name.
	 *
	 * @param section the top-level array, such as {@code membership} or {@code cohorts}
	 * @param name    the case name
	 * @return the case node
	 * @throws IllegalArgumentException when the section holds no case with that name
	 */
	public static JsonNode caseNamed(String section, String name) {
		for (JsonNode candidate : ROOT.get(section)) {
			if (candidate.get("name").asString().equals(name)) {
				return candidate;
			}
		}
		throw new IllegalArgumentException("no " + section + " case named " + name);
	}

	/**
	 * Writes a case's events with their timestamps and receipt clocks. An event may name its own project; otherwise the
	 * case's project is used.
	 *
	 * @param client         the ClickHouse client
	 * @param caseNode       the case
	 * @param retentionDays  the retention each event carries
	 */
	public static void insertEvents(Client client, JsonNode caseNode, int retentionDays) {
		String defaultProject = caseNode.get("project").asString();
		String kind = caseNode.get("kind").asString();
		StringBuilder rows = new StringBuilder();
		for (JsonNode event : caseNode.get("events")) {
			String project = event.has("project") ? event.get("project").asString() : defaultProject;
			if (!rows.isEmpty()) {
				rows.append(", ");
			}
			rows.append("('").append(project(project)).append("', '").append(kind).append("', '")
				.append(event.get("name").asString()).append("', '").append(event.get("actor").asString())
				.append("', fromUnixTimestamp64Milli(").append(event.get("at").asLong())
				.append("), fromUnixTimestamp64Milli(").append(event.get("received").asLong())
				.append("), ").append(retentionDays).append(")");
		}
		client.execute("INSERT INTO events (project_id, actor_kind, event_name, actor_id, timestamp, received_at, "
			+ "retention_days) " + SharedClickHouse.SYNCHRONOUS_INSERT + "VALUES " + rows).join();
	}

	private static JsonNode load() {
		try {
			return new ObjectMapper().readTree(Files.readString(VECTORS));
		} catch (IOException exception) {
			throw new IllegalStateException("cannot read " + VECTORS, exception);
		}
	}
}
