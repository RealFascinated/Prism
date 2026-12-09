package cc.fascinated.prism.identity.invite.repository;

import cc.fascinated.prism.identity.invite.model.InviteProjectGrantId;
import cc.fascinated.prism.identity.invite.model.InviteProjectGrantRow;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InviteProjectGrantRepository extends JpaRepository<InviteProjectGrantRow, InviteProjectGrantId> {

	@Query("SELECT g FROM InviteProjectGrantRow g WHERE g.id.inviteId IN :inviteIds ORDER BY g.id.projectId")
	List<InviteProjectGrantRow> findAllOfInvites(@Param("inviteIds") Collection<UUID> inviteIds);
}
