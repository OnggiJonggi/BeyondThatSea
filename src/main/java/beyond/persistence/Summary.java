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
@Table(name = "summary", schema = "beyond")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Summary {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "summary_id", nullable = false)
	private Long summaryId;

	@Column(name = "conversation_id", nullable = false)
	private Long conversationId;

	@Column(name = "parent_summary_id")
	private Long parentSummaryId;

	@Column(name = "summary_level", nullable = false)
	private int summaryLevel;

	@Column(name = "start_turn_id", nullable = false)
	private Long startTurnId;

	@Column(name = "end_turn_id", nullable = false)
	private Long endTurnId;

	@Column(name = "content", nullable = false, columnDefinition = "text")
	private String content;

	@Column(name = "token_count", nullable = false)
	private int tokenCount;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public Summary(Long conversationId, int summaryLevel, Long startTurnId, Long endTurnId, String content,
			int tokenCount, Instant now) {
		this.conversationId = conversationId;
		this.summaryLevel = summaryLevel;
		this.startTurnId = startTurnId;
		this.endTurnId = endTurnId;
		this.content = content;
		this.tokenCount = tokenCount;
		this.createdAt = now;
	}

	public void attachTo(Summary parent) {
		if (!conversationId.equals(parent.conversationId) || parent.summaryId == null
				|| parent.summaryLevel != summaryLevel + 1) {
			throw new IllegalArgumentException("같은 대화에서 한 단계 높은 요약이 필요합니다.");
		}
		parentSummaryId = parent.summaryId;
	}

}
