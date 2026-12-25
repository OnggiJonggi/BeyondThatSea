package beyond.persistence;

import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface InferenceRequestRepository extends Repository<InferenceRequest, Long> {

	<S extends InferenceRequest> S save(S entity);

	@Query("""
			select r from InferenceRequest r join Conversation c on c.conversationId = r.conversationId
			where c.memberId = :memberId and c.conversationId = :conversationId and c.deletedAt is null
			and r.inferenceRequestId = :requestId
			""")
	Optional<InferenceRequest> findAttempt(Long memberId, Long conversationId, Long requestId);

}
