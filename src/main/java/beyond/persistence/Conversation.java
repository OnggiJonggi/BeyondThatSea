package beyond.persistence;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "conversation", schema = "beyond")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Conversation {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "conversation_id", nullable = false)
	private Long conversationId;

	@Column(name = "member_id", nullable = false)
	private Long memberId;

	@Column(name = "current_turn_id")
	private Long currentTurnId;

	@Column(name = "title", nullable = false, length = 200)
	private String title;

	@Column(name = "last_message_at")
	private Instant lastMessageAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	public Conversation(Long memberId, String title, Instant now) {
		this.memberId = memberId;
		this.title = title;
		this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
		this.updatedAt = createdAt;
	}

	public void moveHeadTo(ChatTurn turn, Instant now) {
		if (turn != null && (turn.getChatTurnId() == null || !turn.getConversationId().equals(conversationId)
				|| turn.getDeletedAt() != null)) {
			throw new IllegalArgumentException("같은 대화에 저장된 미삭제 턴이 필요합니다.");
		}
		currentTurnId = turn == null ? null : turn.getChatTurnId();
		lastMessageAt = turn == null ? null : turn.getCreatedAt();
		// 끝점이 원래대로 돌아와도 진행 중인 추론이 변경을 감지하도록 DB 정밀도에서 단조 증가시킨다.
		Instant previous = updatedAt.truncatedTo(ChronoUnit.MICROS);
		Instant current = now.truncatedTo(ChronoUnit.MICROS);
		updatedAt = current.isAfter(previous) ? current : previous.plus(1, ChronoUnit.MICROS);
	}

	public void markDeleted(Instant now) {
		deletedAt = now;
		updatedAt = now;
	}

}
