package cc.fascinated.prism.tenancy.project.icon;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.tenancy.project.dto.ProjectResponse;
import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import cc.fascinated.prism.platform.storage.ObjectStorage;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A project's icon: one 256x256 WebP in object storage whose existence and version are tracked by
 * {@code projects.icon_updated_at}. An upload writes the object before the column, and a removal commits the cleared
 * column before deleting the object, so the column never points at a missing object. A leftover object is harmless
 * because the next upload or the project deletion overwrites or removes it.
 */
@Service
public class ProjectIconService {

	private static final String CONTENT_TYPE = IconProcessor.CONTENT_TYPE;

	private final AccessService accessService;
	private final ProjectRepository projectRepository;
	private final ObjectStorage objectStorage;
	private final IconProperties iconProperties;
	private final Clock clock;

	public ProjectIconService(AccessService accessService, ProjectRepository projectRepository,
		ObjectStorage objectStorage, IconProperties iconProperties, Clock clock) {
		this.accessService = accessService;
		this.projectRepository = projectRepository;
		this.objectStorage = objectStorage;
		this.iconProperties = iconProperties;
		this.clock = clock;
	}

	/**
	 * An icon the caller may read: its version tag, and its bytes fetched on demand so a cached copy costs no
	 * storage read.
	 *
	 * @param etag    the quoted entity tag, changing with every upload
	 * @param content fetches the WebP bytes
	 */
	public record IconDownload(String etag, Supplier<byte[]> content) {
	}

	/**
	 * Replaces the project's icon with the processed upload.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @param upload    the raw uploaded image
	 * @return the updated project
	 * @throws ApiException 400 {@code invalid_icon}, 413 {@code icon_too_large}, 409 {@code project_archived}
	 */
	@Transactional
	public ProjectResponse setIcon(UUID userId, UUID projectId, byte[] upload) {
		ProjectAccess access = accessService.requireActiveProjectPermission(userId, projectId,
			ProjectPermission.EDIT_SETTINGS);
		byte[] icon = IconProcessor.toIcon(upload, iconProperties.maxUploadSize().toBytes());
		objectStorage.put(objectKey(projectId), icon, CONTENT_TYPE);
		access.project().changeIcon(clock.instant().truncatedTo(ChronoUnit.MICROS));
		return ProjectResponse.of(access.project(), access.role());
	}

	/**
	 * Removes the project's icon. Removing a missing icon changes nothing.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @throws ApiException 409 {@code project_archived}
	 */
	public void removeIcon(UUID userId, UUID projectId) {
		accessService.requireActiveProjectPermission(userId, projectId, ProjectPermission.EDIT_SETTINGS);
		projectRepository.clearIcon(projectId);
		objectStorage.delete(objectKey(projectId));
	}

	/**
	 * Finds the project's icon for a viewer.
	 *
	 * @param userId    the acting user
	 * @param projectId the project
	 * @return the icon
	 * @throws ApiException 404 {@code icon_not_found} when the project has none
	 */
	@Transactional(readOnly = true)
	public IconDownload getIcon(UUID userId, UUID projectId) {
		ProjectRow project = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project();
		Instant updatedAt = project.getIconUpdatedAt();
		if (updatedAt == null) {
			throw iconNotFound();
		}
		String etag = "\"" + ChronoUnit.MICROS.between(Instant.EPOCH, updatedAt) + "\"";
		return new IconDownload(etag, () -> objectStorage.get(objectKey(projectId)).orElseThrow(
			ProjectIconService::iconNotFound).content());
	}

	/**
	 * Deletes the stored icon object of a project, whether or not it has one. Used when the project is removed.
	 *
	 * @param projectId the project
	 */
	public void deleteObject(UUID projectId) {
		objectStorage.delete(objectKey(projectId));
	}

	private static String objectKey(UUID projectId) {
		return "project-icons/" + projectId + ".webp";
	}

	private static ApiException iconNotFound() {
		return new ApiException(HttpStatus.NOT_FOUND, "icon_not_found", "This project has no icon");
	}
}
