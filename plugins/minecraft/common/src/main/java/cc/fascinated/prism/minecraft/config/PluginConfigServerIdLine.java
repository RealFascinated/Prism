package cc.fascinated.prism.minecraft.config;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Adds the server ID line to a config.yml as text. It is the only text edit of the file: the library cannot write
 * comments back, so the inserted line goes under the existing ID comment and every other line keeps its place.
 */
final class PluginConfigServerIdLine {

	/** The comment kept above the server ID, so the owner knows not to copy the ID to another server. */
	static final String ID_COMMENT = "# Leave this ID alone. Do not copy it to another server. Delete this line to get a new ID.";

	private static final String SERVER_SECTION = "server";
	private static final Pattern SERVER_HEADER = Pattern.compile("server:\\s*(#.*)?");

	/**
	 * Returns the file with a server ID line added to the server section, after the section's last content. The ID
	 * comment is added above it unless it is already there. A missing server section is appended at the end. The caller
	 * must ensure the file has no server ID line yet.
	 *
	 * @param text the current file text
	 * @param id the server ID to write
	 * @return the updated file text
	 */
	static String insert(String text, UUID id) {
		String idLine = "  id: \"" + id + "\"";
		List<String> lines = new ArrayList<>(List.of(text.split("\n", -1)));
		int header = -1;
		for (int index = 0; index < lines.size(); index++) {
			if (SERVER_HEADER.matcher(lines.get(index)).matches()) {
				header = index;
				break;
			}
		}
		if (header < 0) {
			while (!lines.isEmpty() && lines.getLast().isEmpty()) {
				lines.removeLast();
			}
			lines.add(SERVER_SECTION + ":");
			lines.add("  " + ID_COMMENT);
			lines.add(idLine);
			lines.add("");
			return String.join("\n", lines);
		}

		int sectionEnd = header + 1;
		while (sectionEnd < lines.size() && (lines.get(sectionEnd).isBlank() || lines.get(sectionEnd).startsWith(" "))) {
			sectionEnd++;
		}
		int insertAfter = header;
		boolean hasComment = false;
		for (int index = header + 1; index < sectionEnd; index++) {
			String sectionLine = lines.get(index);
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
		lines.addAll(insertAfter + 1, additions);
		return String.join("\n", lines);
	}
}
