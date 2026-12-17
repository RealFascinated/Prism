package cc.fascinated.prism.analytics.game.minecraft.protocol.service;

import cc.fascinated.prism.analytics.game.minecraft.MinecraftProtocolVersion;
import cc.fascinated.prism.analytics.game.minecraft.protocol.dto.MinecraftProtocolVersionResponse;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Lists the Minecraft game versions Prism can name from a protocol number, so a client breakdown can show names next to the
 * raw numbers. The list is fixed in code; it carries no project data.
 */
@Service
public class MinecraftProtocolVersionService {

	/**
	 * Lists the named versions, newest protocol first.
	 *
	 * @return the named versions
	 */
	public List<MinecraftProtocolVersionResponse> list() {
		return Arrays.stream(MinecraftProtocolVersion.values())
			.sorted(Comparator.comparingInt(MinecraftProtocolVersion::protocol).reversed())
			.map((version) -> new MinecraftProtocolVersionResponse(version.protocol(), version.label()))
			.toList();
	}
}
