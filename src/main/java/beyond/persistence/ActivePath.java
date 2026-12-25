package beyond.persistence;

final class ActivePath {

	// 삭제된 조상에서 끊긴 경로는 일부만 반환하지 않는다.
	static final String SQL = """
			WITH RECURSIVE path AS (
			    SELECT t.chat_turn_id, t.previous_turn_id, 0 AS depth
			    FROM beyond.conversation c
			    JOIN beyond.chat_turn t ON t.chat_turn_id = c.current_turn_id
			    WHERE c.member_id = :memberId AND c.conversation_id = :conversationId
			      AND c.deleted_at IS NULL AND t.deleted_at IS NULL
			    UNION ALL
			    SELECT t.chat_turn_id, t.previous_turn_id, p.depth + 1
			    FROM path p
			    JOIN beyond.chat_turn t ON t.chat_turn_id = p.previous_turn_id
			    WHERE t.deleted_at IS NULL
			), active_path AS (
			    SELECT * FROM path WHERE EXISTS (SELECT 1 FROM path WHERE previous_turn_id IS NULL)
			)
			""";

	private ActivePath() {
	}

}
