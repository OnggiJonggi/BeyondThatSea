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

	// 추론 중 대화가 삭제돼도 원래 소유자의 요청은 취소 상태로 종료할 수 있어야 한다.
	@Query(value = """
			SELECT r.* FROM beyond.inference_request r
			JOIN beyond.conversation c ON c.conversation_id = r.conversation_id
			WHERE c.member_id = :memberId AND c.conversation_id = :conversationId
			  AND r.inference_request_id = :requestId
			FOR UPDATE OF r
			""", nativeQuery = true)
	Optional<InferenceRequest> lockOwnedAttempt(Long memberId, Long conversationId, Long requestId);

}
