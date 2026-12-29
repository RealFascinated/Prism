package cc.fascinated.prism.analytics.ingest.validation.actor;

import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistries;
import cc.fascinated.prism.analytics.ingest.service.ManagedKeyRegistry;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.analytics.pack.model.ProjectPack.ManagedKey;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * The event catalogue of every project type.
 */
@Component
public class IngestCatalogues {

	private final PackRegistry packRegistry;
	private final Map<String, IngestCatalogue> cataloguesByType = new HashMap<>();

	public IngestCatalogues(PackRegistry packRegistry, ManagedKeyRegistries registries) {
		this.packRegistry = packRegistry;
		for (ProjectPack pack : packRegistry.list()) {
			Map<String, ManagedKeyRegistry> managedKeys = new LinkedHashMap<>();
			for (ManagedKey managed : pack.managedKeys()) {
				managedKeys.put(managed.key(), registries.require(managed.registry()));
			}
			cataloguesByType.put(pack.type(), new IngestCatalogue(pack, managedKeys));
		}
	}

	/**
	 * Returns the catalogue of a project type.
	 *
	 * @param type the project's type
	 * @return the catalogue
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_project_type} when no pack has that type
	 */
	public IngestCatalogue require(String type) {
		return cataloguesByType.get(packRegistry.require(type).type());
	}
}
