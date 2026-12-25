package beyond.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface SummaryRepository extends Repository<Summary, Long> {

	<S extends Summary> S save(S entity);

	@Query(value = ActivePath.SQL + """
			SELECT s.* FROM beyond.summary s
			JOIN active_path first_turn ON first_turn.chat_turn_id = s.start_turn_id
			JOIN active_path last_turn ON last_turn.chat_turn_id = s.end_turn_id
			WHERE s.conversation_id = :conversationId AND s.parent_summary_id IS NULL
			ORDER BY first_turn.depth DESC
			""", nativeQuery = true)
	List<Summary> findActiveRoots(Long memberId, Long conversationId);

	// FK가 남은 하위 요약과 요청의 참조를 비우므로 삭제 후 영속성 컨텍스트를 갱신한다.
	@Modifying(flushAutomatically = true, clearAutomatically = true)
	@Query(value = """
			WITH RECURSIVE invalid AS (
			    SELECT s.summary_id, s.parent_summary_id
			    FROM beyond.summary s JOIN beyond.conversation c ON c.conversation_id = s.conversation_id
			    WHERE c.member_id = :memberId AND c.conversation_id = :conversationId
			      AND c.deleted_at IS NULL AND s.summary_id = :summaryId
			    UNION
			    SELECT s.summary_id, s.parent_summary_id
			    FROM beyond.summary s JOIN invalid i ON s.summary_id = i.parent_summary_id
			)
			DELETE FROM beyond.summary WHERE conversation_id = :conversationId
			AND summary_id IN (SELECT summary_id FROM invalid)
			""", nativeQuery = true)
	int deleteWithAncestors(Long memberId, Long conversationId, Long summaryId);

}
