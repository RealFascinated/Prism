package cc.fascinated.prism.minecraft.config;

import static cc.fascinated.prism.minecraft.config.PluginConfigFile.ENTRY_REPORTING_PATH;

import cc.fascinated.prism.client.ServerIdentity;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads and validates config.yml. On first start, or when the server ID line is missing, it writes the file with a
 * new UUIDv7 before any delivery can start, so a server never runs without a saved ID.
 */
public final class PluginConfigLoader {

	private static final String URL_PATH = "prism.url";
	private static final String API_KEY_PATH = "prism.api-key";
	private static final String NAME_PATH = "server.name";
	private static final String GEO_PATH = "geo.enabled";

	private static final Set<String> SHARED_PATHS = Set.of(URL_PATH, API_KEY_PATH, NAME_PATH, PluginConfigDocument.ID_PATH, GEO_PATH);
	private static final Pattern SERVER_ID_PATTERN = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
	private static final Pattern DURATION_PATTERN = Pattern.compile("([0-9]{1,6})([sm])");
	private static final int MAX_SERVER_NAME_CODE_POINTS = 64;

	/**
	 * Loads the configuration, creating the file from the packaged defaults on first start and adding a server ID when
	 * the line is absent. Problems are returned, never thrown, so the caller can show them to the admin.
	 *
	 * @param configFile the platform's config file, which also says which platform-only settings it accepts
	 * @return the usable settings, or the faults that keep delivery off
	 */
	public static PluginConfigLoad load(PluginConfigFile configFile) {
		String storedText;
		String text;
		try {
			storedText = configFile.readText();
			text = storedText != null ? storedText : configFile.defaultText();
		} catch (IOException readFailure) {
			return failure(PluginFault.Kind.PERSISTENCE_FAILED, null, "The config file cannot be read.");
		}
		boolean firstStart = storedText == null;

		PluginConfigDocument document;
		try {
			document = PluginConfigDocument.parse(text);
		} catch (IllegalArgumentException parseFailure) {
			return failure(PluginFault.Kind.INVALID_SETTING, null, "The config file is not valid: " + parseFailure.getMessage() + ".");
		}

		Set<String> platformPaths = configFile.platformPaths();
		List<PluginFault> faults = new ArrayList<>();
		for (String path : document.paths()) {
			if (!SHARED_PATHS.contains(path) && !platformPaths.contains(path)) {
				faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, path, "This option is not known. Remove it."));
			}
		}

		String prismUrl = validatePrismUrl(document.value(URL_PATH), faults);
		String apiKey = validateApiKey(document.value(API_KEY_PATH), faults);
		String serverName = validateServerName(document.value(NAME_PATH), faults);
		boolean geoEnabled = parseBoolean(GEO_PATH, document.value(GEO_PATH), true, faults);
		PluginConfig.EntryReporting entryReporting = parseEntryReporting(platformPaths.contains(ENTRY_REPORTING_PATH) ? document.value(ENTRY_REPORTING_PATH) : null, faults);
		PluginSessions sessions = parseSessions(document, faults);
		PluginCollectors collectors = parseCollectors(document, faults);

		boolean idAbsent = !document.has(PluginConfigDocument.ID_PATH);
		ServerIdentity identity = idAbsent ? ServerIdentity.generate() : parseServerId(document.value(PluginConfigDocument.ID_PATH), faults);

		if ((firstStart || idAbsent) && identity != null) {
			String updatedText = idAbsent ? PluginConfigServerIdLine.insert(text, identity.id()) : text;
			try {
				configFile.writeText(updatedText);
			} catch (IOException writeFailure) {
				faults.add(new PluginFault(PluginFault.Kind.PERSISTENCE_FAILED, PluginConfigDocument.ID_PATH, "The server ID could not be saved to the config file. Check that the file is writable."));
			}
		}

		if (!faults.isEmpty() || identity == null) {
			return new PluginConfigLoad(null, List.copyOf(faults));
		}
		return new PluginConfigLoad(new PluginConfig(prismUrl, apiKey, serverName, identity, geoEnabled, entryReporting, sessions, collectors), List.of());
	}

	private static PluginConfigLoad failure(PluginFault.Kind kind, String setting, String detail) {
		return new PluginConfigLoad(null, List.of(new PluginFault(kind, setting, detail)));
	}

	private static String validatePrismUrl(String rawUrl, List<PluginFault> faults) {
		if (rawUrl == null || rawUrl.isBlank()) {
			faults.add(new PluginFault(PluginFault.Kind.MISSING_SETTING, URL_PATH, "Enter the Prism API address, for example https://analytics.example.com/api."));
			return null;
		}
		String url = rawUrl.strip();
		URI uri;
		try {
			uri = new URI(url);
		} catch (URISyntaxException syntaxFailure) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, URL_PATH, "The Prism API address is not a valid URL."));
			return null;
		}
		String scheme = uri.getScheme();
		boolean httpScheme = "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
		boolean usable = uri.isAbsolute() && httpScheme && uri.getHost() != null
			&& uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null;
		if (!usable) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, URL_PATH, "The Prism API address must be an absolute http or https address with no user name, query or fragment."));
			return null;
		}
		return stripTrailingSlashes(url);
	}

	private static String stripTrailingSlashes(String url) {
		int end = url.length();
		while (end > 0 && url.charAt(end - 1) == '/') {
			end--;
		}
		return url.substring(0, end);
	}

	private static String validateApiKey(String rawKey, List<PluginFault> faults) {
		if (rawKey == null || rawKey.isBlank()) {
			faults.add(new PluginFault(PluginFault.Kind.MISSING_SETTING, API_KEY_PATH, "Enter the secret key for this project."));
			return null;
		}
		return rawKey.strip();
	}

	private static String validateServerName(String rawName, List<PluginFault> faults) {
		if (rawName == null || rawName.isBlank()) {
			faults.add(new PluginFault(PluginFault.Kind.MISSING_SETTING, NAME_PATH, "Enter a name to show in Prism."));
			return null;
		}
		String name = rawName.strip();
		boolean printable = name.codePoints().noneMatch(Character::isISOControl);
		if (!printable || name.codePointCount(0, name.length()) > MAX_SERVER_NAME_CODE_POINTS) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, NAME_PATH, "Use 1 to 64 printable characters for the server name."));
			return null;
		}
		return name;
	}

	private static boolean parseBoolean(String path, String rawValue, boolean fallback, List<PluginFault> faults) {
		if (rawValue == null) {
			return fallback;
		}
		if (!"true".equals(rawValue) && !"false".equals(rawValue)) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, path, "Use true or false."));
			return fallback;
		}
		return Boolean.parseBoolean(rawValue);
	}

	private static PluginSessions parseSessions(PluginConfigDocument document, List<PluginFault> faults) {
		PluginSessions defaults = PluginSessions.DEFAULT;
		Duration afkTimeout = parseDuration(PluginSessions.AFK_TIMEOUT_PATH, document.value(PluginSessions.AFK_TIMEOUT_PATH),
			PluginSessions.AFK_TIMEOUT_MIN, PluginSessions.AFK_TIMEOUT_MAX, defaults.afkTimeout(), faults);
		boolean countInput = parseBoolean(PluginSessions.COUNT_INPUT_PATH, document.value(PluginSessions.COUNT_INPUT_PATH), defaults.countInput(), faults);
		Duration rejoinGrace = parseDuration(PluginSessions.REJOIN_GRACE_PATH, document.value(PluginSessions.REJOIN_GRACE_PATH),
			Duration.ZERO, PluginSessions.REJOIN_GRACE_MAX, defaults.rejoinGrace(), faults);
		Duration heartbeat = parseDuration(PluginSessions.HEARTBEAT_PATH, document.value(PluginSessions.HEARTBEAT_PATH),
			PluginSessions.HEARTBEAT_MIN, PluginSessions.HEARTBEAT_MAX, defaults.heartbeat(), faults);
		return new PluginSessions(afkTimeout, countInput, rejoinGrace, heartbeat);
	}

	/**
	 * Reads the {@code collectors} block. Each reading has its own range; the world size is read far less often than the
	 * rest, so its range is wider.
	 *
	 * @param document the parsed file
	 * @param faults receives a fault for each setting that is malformed or out of range
	 * @return the collector settings, with the defaults for every absent line
	 */
	private static PluginCollectors parseCollectors(PluginConfigDocument document, List<PluginFault> faults) {
		PluginCollectors defaults = PluginCollectors.DEFAULT;
		PluginCollectors.Reading online = parseReading(PluginCollectors.ONLINE_PATH, document, defaults.online(), PluginCollectors.INTERVAL_MIN, PluginCollectors.INTERVAL_MAX, faults);
		PluginCollectors.Reading ticks = parseReading(PluginCollectors.TICKS_PATH, document, defaults.ticks(), PluginCollectors.INTERVAL_MIN, PluginCollectors.INTERVAL_MAX, faults);
		PluginCollectors.Reading memory = parseReading(PluginCollectors.MEMORY_PATH, document, defaults.memory(), PluginCollectors.INTERVAL_MIN, PluginCollectors.INTERVAL_MAX, faults);
		PluginCollectors.Reading worlds = parseReading(PluginCollectors.WORLDS_PATH, document, defaults.worlds(), PluginCollectors.INTERVAL_MIN, PluginCollectors.INTERVAL_MAX, faults);
		PluginCollectors.Mobs mobs = parseMobs(document, defaults.mobs(), faults);
		PluginCollectors.Reading worldSize = parseReading(PluginCollectors.WORLD_SIZE_PATH, document, defaults.worldSize(),
			PluginCollectors.WORLD_SIZE_INTERVAL_MIN, PluginCollectors.WORLD_SIZE_INTERVAL_MAX, faults);
		return new PluginCollectors(online, ticks, memory, worlds, mobs, worldSize);
	}

	private static PluginCollectors.Reading parseReading(String basePath, PluginConfigDocument document, PluginCollectors.Reading fallback,
		Duration minimum, Duration maximum, List<PluginFault> faults) {
		boolean enabled = parseBoolean(basePath + ".enabled", document.value(basePath + ".enabled"), fallback.enabled(), faults);
		Duration interval = parseDuration(basePath + ".interval", document.value(basePath + ".interval"), minimum, maximum, fallback.interval(), faults);
		return new PluginCollectors.Reading(enabled, interval);
	}

	private static PluginCollectors.Mobs parseMobs(PluginConfigDocument document, PluginCollectors.Mobs fallback, List<PluginFault> faults) {
		boolean enabled = parseBoolean(PluginCollectors.MOBS_PATH + ".enabled", document.value(PluginCollectors.MOBS_PATH + ".enabled"), fallback.enabled(), faults);
		Duration interval = parseDuration(PluginCollectors.MOBS_PATH + ".interval", document.value(PluginCollectors.MOBS_PATH + ".interval"),
			PluginCollectors.INTERVAL_MIN, PluginCollectors.INTERVAL_MAX, fallback.interval(), faults);
		int maxTypes = parseMaxTypes(document.value(PluginCollectors.MAX_TYPES_PATH), fallback.maxTypes(), faults);
		return new PluginCollectors.Mobs(enabled, interval, maxTypes);
	}

	private static int parseMaxTypes(String rawValue, int fallback, List<PluginFault> faults) {
		if (rawValue == null) {
			return fallback;
		}
		try {
			int maxTypes = Integer.parseInt(rawValue.strip());
			if (maxTypes >= PluginCollectors.MAX_TYPES_MIN && maxTypes <= PluginCollectors.MAX_TYPES_MAX) {
				return maxTypes;
			}
		} catch (NumberFormatException notANumber) {
			// Reported below with the same message as an out-of-range value.
		}
		faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, PluginCollectors.MAX_TYPES_PATH,
			"Use a number from " + PluginCollectors.MAX_TYPES_MIN + " to " + PluginCollectors.MAX_TYPES_MAX + "."));
		return fallback;
	}

	/**
	 * Parses a duration written as whole seconds or minutes, such as {@code 10s} or {@code 1m}, and checks its range.
	 *
	 * @param path the setting's path, used for its fault
	 * @param rawValue the text of the setting, or null when the line is absent
	 * @param minimum the shortest accepted duration
	 * @param maximum the longest accepted duration
	 * @param fallback the value used when the line is absent or invalid
	 * @param faults receives a fault when the text is malformed or out of range
	 * @return the parsed duration, or the fallback
	 */
	private static Duration parseDuration(String path, String rawValue, Duration minimum, Duration maximum, Duration fallback, List<PluginFault> faults) {
		if (rawValue == null) {
			return fallback;
		}
		Matcher matcher = DURATION_PATTERN.matcher(rawValue.strip());
		if (!matcher.matches()) {
			faults.add(outOfRange(path, minimum, maximum));
			return fallback;
		}
		long amount = Long.parseLong(matcher.group(1));
		Duration duration = "m".equals(matcher.group(2)) ? Duration.ofMinutes(amount) : Duration.ofSeconds(amount);
		if (duration.compareTo(minimum) < 0 || duration.compareTo(maximum) > 0) {
			faults.add(outOfRange(path, minimum, maximum));
			return fallback;
		}
		return duration;
	}

	private static PluginFault outOfRange(String path, Duration minimum, Duration maximum) {
		return new PluginFault(PluginFault.Kind.INVALID_SETTING, path, "Use a time from " + describe(minimum) + " to " + describe(maximum) + ", such as 1m.");
	}

	/**
	 * Writes a duration the way the config does: whole minutes as {@code 30m}, anything else as seconds.
	 *
	 * @param duration the duration to describe
	 * @return the short text
	 */
	private static String describe(Duration duration) {
		long seconds = duration.toSeconds();
		return seconds % 60 == 0 && seconds > 0 ? (seconds / 60) + "m" : seconds + "s";
	}

	private static PluginConfig.EntryReporting parseEntryReporting(String rawValue, List<PluginFault> faults) {
		if (rawValue == null) {
			return PluginConfig.EntryReporting.AUTO;
		}
		return switch (rawValue) {
			case "auto" -> PluginConfig.EntryReporting.AUTO;
			case "on" -> PluginConfig.EntryReporting.ON;
			case "off" -> PluginConfig.EntryReporting.OFF;
			default -> {
				faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, ENTRY_REPORTING_PATH, "Use auto, on or off."));
				yield PluginConfig.EntryReporting.AUTO;
			}
		};
	}

	private static ServerIdentity parseServerId(String rawId, List<PluginFault> faults) {
		if (rawId == null || !SERVER_ID_PATTERN.matcher(rawId).matches()) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SERVER_ID, PluginConfigDocument.ID_PATH, "The server ID is malformed. Delete its line to get a new ID."));
			return null;
		}
		return new ServerIdentity(UUID.fromString(rawId));
	}
}
