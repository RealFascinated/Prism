package cc.fascinated.prism.minecraft;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The text of a config.yml, read and changed line by line. Only the flat two-level layout the plugins ship is
 * understood. Writing the server ID only inserts lines, so every existing comment and line keeps its place.
 */
final class PluginConfigDocument {

	/** The comment kept above the server ID, so the owner knows not to copy the ID to another server. */
	static final String ID_COMMENT = "# Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.";

	static final String ID_PATH = "server.id";

	private static final String SERVER_SECTION = "server";
	private static final Pattern SETTING_KEY = Pattern.compile("[A-Za-z0-9_-]+");
	private static final Pattern SERVER_HEADER = Pattern.compile("server:\\s*(#.*)?");

	private final List<String> lines;
	private final Map<String, String> values;

	private PluginConfigDocument(List<String> lines, Map<String, String> values) {
		this.lines = lines;
		this.values = values;
	}

	/**
	 * Reads the settings of a config.yml. Error messages name only line numbers, because the text may hold the secret key.
	 *
	 * @param text the whole file
	 * @return the parsed document
	 * @throws IllegalArgumentException when a line is not a setting in the layout the plugins ship
	 */
	static PluginConfigDocument parse(String text) {
		List<String> lines = List.of(text.split("\n", -1));
		Map<String, String> values = new LinkedHashMap<>();
		String section = null;
		for (int index = 0; index < lines.size(); index++) {
			String line = lines.get(index);
			int lineNumber = index + 1;
			String trimmed = line.strip();
			if (trimmed.isEmpty() || trimmed.startsWith("#")) {
				continue;
			}
			int indent = leadingSpaces(line, lineNumber);
			int colon = line.indexOf(':', indent);
			if (colon < 0 || !SETTING_KEY.matcher(line.substring(indent, colon)).matches()) {
				throw new IllegalArgumentException("line " + lineNumber + " is not a setting");
			}
			String key = line.substring(indent, colon);
			String value = parseValue(line.substring(colon + 1), lineNumber);
			String path;
			if (indent == 0) {
				if (value.isEmpty()) {
					section = key;
					continue;
				}
				section = null;
				path = key;
			} else if (indent == 2 && section != null) {
				path = section + "." + key;
			} else {
				throw new IllegalArgumentException("line " + lineNumber + " is indented where no section allows it");
			}
			if (values.putIfAbsent(path, value) != null) {
				throw new IllegalArgumentException("line " + lineNumber + " repeats a setting");
			}
		}
		return new PluginConfigDocument(lines, values);
	}

	/**
	 * Whether the file has a line for the setting, even when the line's value is blank.
	 *
	 * @param path the dotted path, for example {@code server.id}
	 * @return true when the line is present
	 */
	boolean has(String path) {
		return values.containsKey(path);
	}

	/**
	 * Returns the value of a setting.
	 *
	 * @param path the dotted path
	 * @return the value, empty when the line has no value, or null when the line is absent
	 */
	String value(String path) {
		return values.get(path);
	}

	/**
	 * Lists every setting line in the file.
	 *
	 * @return the dotted paths in file order
	 */
	Set<String> paths() {
		return values.keySet();
	}

	/**
	 * Returns the file with a server ID line added to the server section. The new line goes after the section's last
	 * content, under the ID comment unless it is already there. Every other line is kept as it was. A missing server
	 * section is appended at the end.
	 *
	 * @param id the server ID to write
	 * @return the updated file text
	 * @throws IllegalStateException when the file already has a server ID line
	 */
	String withServerId(UUID id) {
		if (has(ID_PATH)) {
			throw new IllegalStateException("the config file already has a server ID line");
		}
		String idLine = "  id: \"" + id + "\"";
		List<String> updated = new ArrayList<>(lines);
		int header = -1;
		for (int index = 0; index < updated.size(); index++) {
			if (SERVER_HEADER.matcher(updated.get(index)).matches()) {
				header = index;
				break;
			}
		}
		if (header < 0) {
			while (!updated.isEmpty() && updated.getLast().isEmpty()) {
				updated.removeLast();
			}
			updated.add(SERVER_SECTION + ":");
			updated.add("  " + ID_COMMENT);
			updated.add(idLine);
			updated.add("");
			return String.join("\n", updated);
		}

		int sectionEnd = header + 1;
		while (sectionEnd < updated.size() && (updated.get(sectionEnd).isBlank() || updated.get(sectionEnd).startsWith(" "))) {
			sectionEnd++;
		}
		int insertAfter = header;
		boolean hasComment = false;
		for (int index = header + 1; index < sectionEnd; index++) {
			String sectionLine = updated.get(index);
			if (!sectionLine.isBlank()) {
				insertAfter = index;
			}
			if (sectionLine.strip().equals(ID_COMMENT)) {
				hasComment = true;
			}
		}
		List<String> additions = new ArrayList<>();
		if (!hasComment) {
			additions.add("  " + ID_COMMENT);
		}
		additions.add(idLine);
		updated.addAll(insertAfter + 1, additions);
		return String.join("\n", updated);
	}

	private static int leadingSpaces(String line, int lineNumber) {
		int indent = 0;
		while (indent < line.length() && line.charAt(indent) == ' ') {
			indent++;
		}
		if (indent < line.length() && line.charAt(indent) == '\t') {
			throw new IllegalArgumentException("line " + lineNumber + " is indented with a tab");
		}
		return indent;
	}

	private static String parseValue(String rawValue, int lineNumber) {
		String value = rawValue.strip();
		if (value.isEmpty() || value.startsWith("#")) {
			return "";
		}
		char first = value.charAt(0);
		if (first == '"' || first == '\'') {
			int closing = value.indexOf(first, 1);
			if (closing < 0) {
				throw new IllegalArgumentException("line " + lineNumber + " has an unterminated quote");
			}
			String rest = value.substring(closing + 1).strip();
			if (!rest.isEmpty() && !rest.startsWith("#")) {
				throw new IllegalArgumentException("line " + lineNumber + " has text after a quoted value");
			}
			return value.substring(1, closing);
		}
		int commentStart = value.indexOf(" #");
		return (commentStart < 0 ? value : value.substring(0, commentStart)).strip();
	}
}
