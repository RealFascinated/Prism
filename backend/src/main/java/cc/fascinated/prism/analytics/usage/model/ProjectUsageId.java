package cc.fascinated.prism.analytics.usage.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.LocalDate;
import java.util.UUID;

@Embeddable
public record ProjectUsageId(
	@Column(name = "project_id") UUID projectId,
	@Column(name = "day") LocalDate day) implements Serializable {
}
