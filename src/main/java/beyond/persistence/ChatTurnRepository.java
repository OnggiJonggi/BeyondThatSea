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

}
