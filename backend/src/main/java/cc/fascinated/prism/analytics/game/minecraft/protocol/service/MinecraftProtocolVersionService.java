package cc.fascinated.prism.analytics.game.minecraft.protocol.service;

import cc.fascinated.prism.analytics.game.minecraft.MinecraftProjects;
import cc.fascinated.prism.analytics.game.minecraft.MinecraftProtocolVersion;
import cc.fascinated.prism.analytics.game.minecraft.protocol.dto.MinecraftProtocolVersionResponse;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Lists the Minecraft game versions Prism can name from a protocol number, so a client breakdown can show names next to the
 * raw numbers. The list is fixed in code; it carries no project data.
 */
@Service
public class MinecraftProtocolVersionService {

	private final AccessService accessService;

	public MinecraftProtocolVersionService(AccessService accessService) {
		this.accessService = accessService;
	}

	/**
	 * Lists the named versions, newest protocol first.
	 *
	 * @param userId    the caller
	 * @param projectId the project, which must be a Minecraft project the caller may view
	 * @return the named versions
	 * @throws cc.fascinated.prism.common.exception.ApiException 404 {@code project_not_found}, 404 {@code minecraft_not_enabled}
	 */
	public List<MinecraftProtocolVersionResponse> list(UUID userId, UUID projectId) {
		ProjectAccess access = this.accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW);
		MinecraftProjects.require(access.project());
		return Arrays.stream(MinecraftProtocolVersion.values())
			.sorted(Comparator.comparingInt(MinecraftProtocolVersion::protocol).reversed())
			.map((version) -> new MinecraftProtocolVersionResponse(version.protocol(), version.label()))
			.toList();
	}
}
