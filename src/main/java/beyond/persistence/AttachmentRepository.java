package beyond.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface AttachmentRepository extends Repository<Attachment, Long> {

	<S extends Attachment> S save(S entity);

	@Query(value = ActivePath.SQL + """
			SELECT a.* FROM active_path p
			JOIN beyond.attachment a ON a.chat_turn_id = p.chat_turn_id
			WHERE a.deleted_at IS NULL
			ORDER BY p.depth DESC, a.display_order
			""", nativeQuery = true)
	List<Attachment> findActiveAttachments(Long memberId, Long conversationId);

}
