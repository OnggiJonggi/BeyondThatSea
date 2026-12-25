package beyond.persistence;

import java.time.Instant;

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
@Table(name = "chat_turn", schema = "beyond")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatTurn {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "chat_turn_id", nullable = false)
	private Long chatTurnId;

	@Column(name = "conversation_id", nullable = false, updatable = false)
	private Long conversationId;

	@Column(name = "previous_turn_id", updatable = false)
	private Long previousTurnId;

	@Column(name = "revised_from_turn_id", updatable = false)
	private Long revisedFromTurnId;

	@Column(name = "question_content", nullable = false, columnDefinition = "text")
	private String questionContent;

	@Column(name = "answer_content", nullable = false, columnDefinition = "text")
	private String answerContent;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	public ChatTurn(Long conversationId, Long previousTurnId, Long revisedFromTurnId, String questionContent,
			String answerContent, Instant now) {
		this.conversationId = conversationId;
		this.previousTurnId = previousTurnId;
		this.revisedFromTurnId = revisedFromTurnId;
		this.questionContent = questionContent;
		this.answerContent = answerContent;
		this.createdAt = now;
	}

	public void markDeleted(Instant now) {
		deletedAt = now;
	}

}
