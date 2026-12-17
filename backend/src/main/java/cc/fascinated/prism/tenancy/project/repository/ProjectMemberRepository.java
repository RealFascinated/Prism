package cc.fascinated.prism.tenancy.project.repository;

import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.tenancy.project.dto.ProjectMemberResponse;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberId;
import cc.fascinated.prism.tenancy.project.model.ProjectMemberRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectMemberRepository extends JpaRepository<ProjectMemberRow, ProjectMemberId> {

	@Query("""
		SELECT new cc.fascinated.prism.tenancy.project.dto.ProjectMemberResponse(u.id, u.email, u.displayName, m.role,
			m.createdAt)
		FROM ProjectMemberRow m JOIN UserRow u ON u.id = m.id.userId
		WHERE m.id.projectId = :projectId
		ORDER BY m.createdAt, u.id""")
	List<ProjectMemberResponse> findMembersOfProject(@Param("projectId") UUID projectId);

	@Query("""
		SELECT new cc.fascinated.prism.tenancy.project.dto.ProjectMemberResponse(u.id, u.email, u.displayName, m.role,
			m.createdAt)
		FROM ProjectMemberRow m JOIN UserRow u ON u.id = m.id.userId
		WHERE m.id.projectId = :projectId AND m.id.userId = :userId""")
	Optional<ProjectMemberResponse> findMemberOfProject(@Param("projectId") UUID projectId,
		@Param("userId") UUID userId);
}
