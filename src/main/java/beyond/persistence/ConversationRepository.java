package beyond.persistence;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ConversationRepository extends Repository<Conversation, Long> {

	<S extends Conversation> S save(S entity);

	Optional<Conversation> findByMemberIdAndConversationIdAndDeletedAtIsNull(Long memberId, Long conversationId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select c from Conversation c where c.memberId = :memberId and c.conversationId = :conversationId and c.deletedAt is null")
	Optional<Conversation> lockActive(Long memberId, Long conversationId);

}
