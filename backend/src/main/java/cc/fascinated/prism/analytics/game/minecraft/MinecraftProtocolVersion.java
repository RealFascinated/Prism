package cc.fascinated.prism.analytics.game.minecraft;

import java.util.Optional;

/**
 * The Minecraft game versions Prism can name from a client's protocol number. The number is what a client reports and
 * is stored as is; the label is only for display. A number not listed here has no name, and is never rounded to one.
 */
public enum MinecraftProtocolVersion {
	PROTOCOL_778(778, "26.4"),
	PROTOCOL_777(777, "26.3"),
	PROTOCOL_776(776, "26.2"),
	PROTOCOL_775(775, "26.1 - 26.1.2"),
	PROTOCOL_774(774, "1.21.11"),
	PROTOCOL_773(773, "1.21.9 & 1.21.10"),
	PROTOCOL_772(772, "1.21.7 & 1.21.8"),
	PROTOCOL_771(771, "1.21.6"),
	PROTOCOL_770(770, "1.21.5"),
	PROTOCOL_769(769, "1.21.4"),
	PROTOCOL_768(768, "1.21.2 & 1.21.3"),
	PROTOCOL_767(767, "1.21 & 1.21.1"),
	PROTOCOL_766(766, "1.20.5 & 1.20.6"),
	PROTOCOL_765(765, "1.20.3 & 1.20.4"),
	PROTOCOL_764(764, "1.20.2"),
	PROTOCOL_763(763, "1.20 & 1.20.1"),
	PROTOCOL_762(762, "1.19.4"),
	PROTOCOL_761(761, "1.19.3"),
	PROTOCOL_760(760, "1.19.1 & 1.19.2"),
	PROTOCOL_759(759, "1.19"),
	PROTOCOL_758(758, "1.18.2"),
	PROTOCOL_757(757, "1.18 & 1.18.1"),
	PROTOCOL_756(756, "1.17.1"),
	PROTOCOL_755(755, "1.17"),
	PROTOCOL_754(754, "1.16.4 & 1.16.5"),
	PROTOCOL_753(753, "1.16.3"),
	PROTOCOL_751(751, "1.16.2"),
	PROTOCOL_736(736, "1.16.1"),
	PROTOCOL_735(735, "1.16"),
	PROTOCOL_578(578, "1.15.2"),
	PROTOCOL_575(575, "1.15.1"),
	PROTOCOL_573(573, "1.15"),
	PROTOCOL_498(498, "1.14.4"),
	PROTOCOL_490(490, "1.14.3"),
	PROTOCOL_485(485, "1.14.2"),
	PROTOCOL_480(480, "1.14.1"),
	PROTOCOL_477(477, "1.14"),
	PROTOCOL_404(404, "1.13.2"),
	PROTOCOL_401(401, "1.13.1"),
	PROTOCOL_393(393, "1.13"),
	PROTOCOL_340(340, "1.12.2"),
	PROTOCOL_338(338, "1.12.1"),
	PROTOCOL_335(335, "1.12"),
	PROTOCOL_316(316, "1.11.1 & 1.11.2"),
	PROTOCOL_315(315, "1.11"),
	PROTOCOL_210(210, "1.10.x"),
	PROTOCOL_110(110, "1.9.3 & 1.9.4"),
	PROTOCOL_109(109, "1.9.2"),
	PROTOCOL_108(108, "1.9.1"),
	PROTOCOL_107(107, "1.9"),
	PROTOCOL_47(47, "1.8.x"),
	PROTOCOL_5(5, "1.7.6 - 1.7.10");

	private final int protocol;
	private final String label;

	MinecraftProtocolVersion(int protocol, String label) {
		this.protocol = protocol;
		this.label = label;
	}

	/**
	 * @return the protocol number a client reports for this version
	 */
	public int protocol() {
		return this.protocol;
	}

	/**
	 * @return the game version as players know it, a range such as {@code 1.21 & 1.21.1} when several releases share one
	 *         protocol number
	 */
	public String label() {
		return this.label;
	}

	/**
	 * Finds the version a protocol number names.
	 *
	 * @param protocol the protocol number a client reported
	 * @return the version, or empty when the number is not one this enum lists
	 */
	public static Optional<MinecraftProtocolVersion> byProtocol(int protocol) {
		for (MinecraftProtocolVersion version : values()) {
			if (version.protocol == protocol) {
				return Optional.of(version);
			}
		}
		return Optional.empty();
	}
}
