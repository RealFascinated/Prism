package cc.fascinated.prism.analytics.game.minecraft;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.tenancy.project.model.ProjectView;
import org.springframework.http.HttpStatus;

/**
 * Knows which projects are Minecraft projects. Every Minecraft endpoint reads the type from the project row on each
 * request, so a project whose type changes stops answering here at once.
 */
public final class MinecraftProjects {

	/** The project type slug the Minecraft pack is registered under. */
	public static final String TYPE = "minecraft";

	/** The actor kind of a Minecraft player, whose sessions carry the server visits. */
	public static final String PLAYER_KIND = "player";

	/**
	 * Refuses a project that is not a Minecraft project.
	 *
	 * @param project the project the request is scoped to
	 * @throws ApiException 404 {@code minecraft_not_enabled} when the project's type is not Minecraft
	 */
	public static void require(ProjectView project) {
		require(project.getType());
	}

	/**
	 * Refuses a project type that is not Minecraft.
	 *
	 * @param projectType the project's type slug
	 * @throws ApiException 404 {@code minecraft_not_enabled} when the type is not Minecraft
	 */
	public static void require(String projectType) {
		if (!TYPE.equals(projectType)) {
			throw new ApiException(HttpStatus.NOT_FOUND, "minecraft_not_enabled",
				"This project is not a Minecraft project");
		}
	}
}
