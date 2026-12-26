package beyond.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ChatTurnRepository extends Repository<ChatTurn, Long> {

	<S extends ChatTurn> S save(S entity);

	@Query(value = ActivePath.SQL + """
			SELECT t.* FROM active_path p
			JOIN beyond.chat_turn t ON t.chat_turn_id = p.chat_turn_id
			ORDER BY p.depth DESC
			""", nativeQuery = true)
	List<ChatTurn> findActivePath(Long memberId, Long conversationId);

	// 성공 요청이 누락된 턴도 남겨 저장 서비스가 불완전한 대화의 사용을 차단한다.
	@Query(value = ActivePath.SQL + """
			SELECT t.chat_turn_id AS "id", t.question_content AS "question", t.answer_content AS "answer",
			       r.token_count AS "tokenCount", r.model_name AS "model", r.provider_type AS "provider"
			FROM active_path p
			JOIN beyond.chat_turn t ON t.chat_turn_id = p.chat_turn_id
			LEFT JOIN beyond.inference_request r ON r.chat_turn_id = t.chat_turn_id
			    AND r.conversation_id = t.conversation_id AND r.request_status = 'SUCCESS'
			ORDER BY p.depth DESC
			""", nativeQuery = true)
	List<TurnRow> findActiveTranscript(Long memberId, Long conversationId);

	interface TurnRow {

		Long getId();

		String getQuestion();

		String getAnswer();

		Integer getTokenCount();

		String getModel();

		String getProvider();

	}

}
