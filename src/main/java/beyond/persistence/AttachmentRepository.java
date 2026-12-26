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

	@Query(value = ActivePath.SQL + """
			SELECT a.chat_turn_id AS "turnId", a.attachment_id AS "id", a.file_name AS "name"
			FROM active_path p
			JOIN beyond.attachment a ON a.chat_turn_id = p.chat_turn_id
			WHERE a.deleted_at IS NULL
			ORDER BY p.depth DESC, a.display_order
			""", nativeQuery = true)
	List<FileName> findActiveFileNames(Long memberId, Long conversationId);

	@Query(value = """
			SELECT a.* FROM beyond.conversation c
			JOIN beyond.member m ON m.member_id = c.member_id AND m.member_status = 'ACTIVE'
			JOIN beyond.chat_turn t ON t.chat_turn_id = c.current_turn_id AND t.conversation_id = c.conversation_id
			JOIN beyond.attachment a ON a.chat_turn_id = t.chat_turn_id
			WHERE c.member_id = :memberId AND c.conversation_id = :conversationId
			  AND c.deleted_at IS NULL AND t.deleted_at IS NULL AND a.deleted_at IS NULL
			ORDER BY a.display_order
			""", nativeQuery = true)
	List<Attachment> findHeadAttachments(Long memberId, Long conversationId);

	interface FileName {

		Long getTurnId();

		Long getId();

		String getName();

	}

}
