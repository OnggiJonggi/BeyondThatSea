package beyond.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "inference_request", schema = "beyond")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InferenceRequest {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "inference_request_id", nullable = false)
	private Long inferenceRequestId;

	@Column(name = "conversation_id", nullable = false)
	private Long conversationId;

	@Column(name = "chat_turn_id")
	private Long chatTurnId;

	@Column(name = "summary_id")
	private Long summaryId;

	@Enumerated(EnumType.STRING)
	@Column(name = "request_type", nullable = false, length = 32)
	private RequestType requestType;

	@Enumerated(EnumType.STRING)
	@Column(name = "request_status", nullable = false, length = 32)
	private RequestStatus requestStatus;

	@Column(name = "model_name", nullable = false, length = 255)
	private String modelName;

	@Enumerated(EnumType.STRING)
	@Column(name = "provider_type", nullable = false, length = 32)
	private ProviderType providerType;

	@Column(name = "token_count")
	private Integer tokenCount;

	@Column(name = "input_token_count")
	private Integer inputTokenCount;

	@Column(name = "output_token_count")
	private Integer outputTokenCount;

	@Column(name = "preprocessing_duration_ms")
	private Long preprocessingDurationMs;

	@Column(name = "first_content_duration_ms")
	private Long firstContentDurationMs;

	@Column(name = "request_duration_ms")
	private Long requestDurationMs;

	@Column(name = "client_first_content_duration_ms")
	private Long clientFirstContentDurationMs;

	@Column(name = "client_total_duration_ms")
	private Long clientTotalDurationMs;

	@Column(name = "requested_at", nullable = false)
	private Instant requestedAt;

	@Column(name = "completed_at")
	private Instant completedAt;

	public InferenceRequest(Long conversationId, RequestType requestType, String modelName, ProviderType providerType,
			Instant now) {
		this.conversationId = conversationId;
		this.requestType = requestType;
		this.modelName = modelName;
		this.providerType = providerType;
		this.requestStatus = RequestStatus.PROCESSING;
		this.requestedAt = now;
	}

	public void completeChat(ChatTurn turn, int tokens, long durationMs, Instant now) {
		if (requestType == RequestType.SUMMARY || !conversationId.equals(turn.getConversationId())
				|| turn.getChatTurnId() == null) {
			throw new IllegalArgumentException("요청과 일치하는 저장된 턴이 필요합니다.");
		}
		finish(RequestStatus.SUCCESS, durationMs, now);
		chatTurnId = turn.getChatTurnId();
		tokenCount = tokens;
	}

	public void completeSummary(Summary summary, long durationMs, Instant now) {
		if (requestType != RequestType.SUMMARY || !conversationId.equals(summary.getConversationId())
				|| summary.getSummaryId() == null) {
			throw new IllegalArgumentException("요청과 일치하는 저장된 요약이 필요합니다.");
		}
		finish(RequestStatus.SUCCESS, durationMs, now);
		summaryId = summary.getSummaryId();
	}

	public void fail(RequestStatus status, long durationMs, Instant now) {
		if (status != RequestStatus.FAILED && status != RequestStatus.CANCELLED && status != RequestStatus.TIMEOUT) {
			throw new IllegalArgumentException("실패, 취소 또는 시간 초과 상태가 필요합니다.");
		}
		finish(status, durationMs, now);
	}

	private void finish(RequestStatus status, long durationMs, Instant now) {
		if (requestStatus != RequestStatus.PROCESSING) {
			throw new IllegalStateException("이미 종료된 요청입니다.");
		}
		requestStatus = status;
		requestDurationMs = durationMs;
		completedAt = now;
	}

	public enum RequestType {

		CHAT, REGENERATE, SUMMARY

	}

	public enum RequestStatus {

		PROCESSING, SUCCESS, FAILED, CANCELLED, TIMEOUT

	}

	public enum ProviderType {

		MODAL

	}

}
