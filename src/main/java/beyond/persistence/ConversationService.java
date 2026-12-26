package beyond.persistence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;

import beyond.persistence.AttachmentRepository.FileName;
import beyond.persistence.ChatTurnRepository.TurnRow;
import beyond.persistence.InferenceRequest.ProviderType;
import beyond.persistence.InferenceRequest.RequestStatus;
import beyond.persistence.InferenceRequest.RequestType;
import beyond.persistence.Member.MemberStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

@Service
@Profile("db")
@RequiredArgsConstructor
@Transactional
public class ConversationService {

	private static final int MAX_TITLE_CODE_POINTS = 200;

	private static final int MAX_NAME_CODE_POINTS = 255;

	private final MemberRepository members;

	private final ConversationRepository conversations;

	private final ChatTurnRepository turns;

	private final AttachmentRepository attachments;

	private final InferenceRequestRepository requests;

	private final SummaryRepository summaries;

	public Long create(Long memberId, String title) {
		requireName(title, MAX_TITLE_CODE_POINTS);
		requireActive(memberId);
		return conversations.save(new Conversation(memberId, title, Instant.now())).getConversationId();
	}

	// 경로와 첨부, 추론 결과를 같은 시점에서 읽되 조회 중에 쓰기를 막지 않는다.
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Transcript transcript(Long memberId, Long conversationId) {
		Conversation conversation = find(memberId, conversationId);
		List<TurnRow> path = checkedTranscript(conversation);
		if (path.isEmpty()) {
			return new Transcript(null, List.of());
		}
		var files = new HashMap<Long, List<DisplayFile>>();
		for (FileName file : attachments.findActiveFileNames(memberId, conversationId)) {
			files.computeIfAbsent(file.getTurnId(), id -> new ArrayList<>())
				.add(new DisplayFile(file.getId(), file.getName()));
		}
		return new Transcript(conversation.getCurrentTurnId(),
				path.stream()
					.map(row -> new DisplayTurn(row.getId(), row.getQuestion(), row.getAnswer(),
							files.getOrDefault(row.getId(), List.of())))
					.toList());
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	History load(Long memberId, Long conversationId) {
		return history(find(memberId, conversationId));
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Attempt begin(Long memberId, Long conversationId, Long expectedHeadId, Question question, String model,
			ProviderType provider) {
		validateInput(question, model, provider);
		requireContent(question);
		Conversation conversation = lock(memberId, conversationId);
		if (!Objects.equals(expectedHeadId, conversation.getCurrentTurnId())) {
			throw new StaleConversationException();
		}
		return start(conversation, history(conversation), question, model, provider, RequestType.CHAT, Set.of());
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Attempt beginRevision(Long memberId, Long conversationId, Long targetTurnId, Question question,
			List<Long> removedAttachmentIds, String model, ProviderType provider) {
		validateInput(question, model, provider);
		Assert.notNull(targetTurnId, "수정할 질문 ID가 필요합니다.");
		Assert.notNull(removedAttachmentIds, "제거할 첨부 목록이 필요합니다.");
		Assert.noNullElements(removedAttachmentIds, "제거할 첨부 ID가 필요합니다.");
		Set<Long> removed = Set.copyOf(removedAttachmentIds);
		Assert.isTrue(removed.size() == removedAttachmentIds.size(), "같은 첨부를 여러 번 제거할 수 없습니다.");

		Conversation conversation = lock(memberId, conversationId);
		if (!targetTurnId.equals(conversation.getCurrentTurnId())) {
			throw new StaleRevisionTargetException("마지막 질문만 수정할 수 있습니다.");
		}
		List<Turn> path = history(conversation).turns();
		List<Turn> previous = path.subList(0, path.size() - 1);
		History context = new History(previous.isEmpty() ? null : previous.getLast().id(), previous);
		Question revised = revise(path.getLast().files(), removed, question);
		return start(conversation, context, revised, model, provider, RequestType.REGENERATE, removed);
	}

	private static Question revise(List<StoredFile> originals, Set<Long> removed, Question question) {
		List<FileInput> files = new ArrayList<>();
		for (StoredFile file : originals) {
			if (!removed.contains(file.id())) {
				files.add(new FileInput(file.name(), file.content()));
			}
		}
		Assert.isTrue(originals.size() - files.size() == removed.size(), "마지막 질문에 없는 첨부입니다.");
		files.addAll(question.files());
		Question revised = new Question(question.text(), files);
		requireContent(revised);
		return revised;
	}

	private static void validateInput(Question question, String model, ProviderType provider) {
		Assert.notNull(question, "질문이 필요합니다.");
		requireText(question.text());
		for (FileInput file : question.files()) {
			requireName(file.name(), MAX_NAME_CODE_POINTS);
			requireText(file.content());
		}
		requireName(model, MAX_NAME_CODE_POINTS);
		Assert.notNull(provider, "추론 공급자가 필요합니다.");
	}

	private static void requireContent(Question question) {
		Assert.isTrue(!question.text().isBlank() || !question.files().isEmpty(), "질문 또는 첨부가 필요합니다.");
	}

	private Attempt start(Conversation conversation, History context, Question question, String model,
			ProviderType provider, RequestType type, Set<Long> removed) {
		InferenceRequest request = requests
			.save(new InferenceRequest(conversation.getConversationId(), type, model, provider, Instant.now()));
		return new Attempt(conversation, request.getInferenceRequestId(), context, question, removed);
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public RequestStatus complete(Attempt attempt, String answer, int tokenCount, long durationMs) {
		return finishSuccess(attempt, answer, tokenCount, durationMs).status();
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public Completion completeTurn(Attempt attempt, String answer, int tokenCount, long durationMs) {
		return finishSuccess(attempt, answer, tokenCount, durationMs);
	}

	private Completion finishSuccess(Attempt attempt, String answer, int tokenCount, long durationMs) {
		requireText(answer);
		Assert.hasText(answer, "답변이 필요합니다.");
		Assert.isTrue(tokenCount >= 0, "턴 토큰 수는 음수일 수 없습니다.");
		return finishTurn(attempt, RequestStatus.SUCCESS, answer, tokenCount, durationMs);
	}

	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public RequestStatus fail(Attempt attempt, RequestStatus status, long durationMs) {
		Assert.isTrue(
				status == RequestStatus.FAILED || status == RequestStatus.CANCELLED || status == RequestStatus.TIMEOUT,
				"실패, 취소 또는 시간 초과 상태가 필요합니다.");
		return finishTurn(attempt, status, null, 0, durationMs).status();
	}

	private Completion finishTurn(Attempt attempt, RequestStatus status, String answer, int tokenCount,
			long durationMs) {
		Assert.notNull(attempt, "추론 시도가 필요합니다.");
		Assert.isTrue(durationMs >= 0, "소요 시간은 음수일 수 없습니다.");
		// 종료 콜백은 대화 → 요청 순서로 잠근다. 대화가 삭제돼도 요청은 종료해야 한다.
		Conversation conversation = conversations.lockActive(attempt.memberId, attempt.conversationId).orElse(null);
		InferenceRequest request = requests
			.lockOwnedAttempt(attempt.memberId, attempt.conversationId, attempt.requestId)
			.orElseThrow();
		if (request.getRequestStatus() != RequestStatus.PROCESSING) {
			return new Completion(request.getRequestStatus(), null);
		}
		Instant now = Instant.now();
		// 벽시계가 역행해도 측정한 소요 시간은 유지하고 DB 종료 시각만 보정한다.
		Instant completedAt = now.isBefore(request.getRequestedAt()) ? request.getRequestedAt() : now;
		if (status != RequestStatus.SUCCESS) {
			request.fail(status, durationMs, completedAt);
			return new Completion(request.getRequestStatus(), null);
		}
		if (conversation == null || !attempt.matches(conversation)
				|| !members.existsByMemberIdAndMemberStatus(attempt.memberId, MemberStatus.ACTIVE)) {
			request.fail(RequestStatus.CANCELLED, durationMs, completedAt);
			return new Completion(request.getRequestStatus(), null);
		}
		boolean revision = request.getRequestType() == RequestType.REGENERATE;
		SavedTurn saved = saveTurn(attempt, revision, answer, now);
		request.completeChat(saved.turn(), tokenCount, durationMs, completedAt);
		conversation.moveHeadTo(saved.turn(), now);
		if (revision) {
			summaries.deleteEndingAtWithAncestors(attempt.memberId, attempt.conversationId, List.of(attempt.headId));
		}
		return new Completion(request.getRequestStatus(), saved.display());
	}

	private SavedTurn saveTurn(Attempt attempt, boolean revision, String answer, Instant now) {
		if (!attempt.removed.isEmpty()) {
			List<Attachment> removed = attachments.findHeadAttachments(attempt.memberId, attempt.conversationId)
				.stream()
				.filter(file -> attempt.removed.contains(file.getAttachmentId()))
				.toList();
			Assert.state(removed.size() == attempt.removed.size(), "수정 대상 첨부가 변경되었습니다.");
			removed.forEach(file -> file.markDeleted(now));
		}
		ChatTurn turn = turns.save(new ChatTurn(attempt.conversationId, attempt.history.headId(),
				revision ? attempt.headId : null, attempt.question.text(), answer, now));
		List<DisplayFile> savedFiles = new ArrayList<>(attempt.question.files().size());
		int order = 1;
		for (FileInput file : attempt.question.files()) {
			Attachment saved = attachments
				.save(new Attachment(turn.getChatTurnId(), file.name(), file.content(), order++, now));
			savedFiles.add(new DisplayFile(saved.getAttachmentId(), saved.getFileName()));
		}
		return new SavedTurn(turn,
				new DisplayTurn(turn.getChatTurnId(), turn.getQuestionContent(), turn.getAnswerContent(), savedFiles));
	}

	private record SavedTurn(ChatTurn turn, DisplayTurn display) {
	}

	public void deleteFrom(Long memberId, Long conversationId, Long expectedHeadId, Long firstDeletedTurnId) {
		Assert.notNull(firstDeletedTurnId, "삭제 구간의 첫 질문 ID가 필요합니다.");
		Conversation conversation = lock(memberId, conversationId);
		Assert.state(Objects.equals(expectedHeadId, conversation.getCurrentTurnId()), "대화의 마지막 질문이 변경되었습니다.");
		List<ChatTurn> path = activePath(conversation);
		int first = 0;
		while (first < path.size() && !path.get(first).getChatTurnId().equals(firstDeletedTurnId)) {
			first++;
		}
		Assert.isTrue(first < path.size(), "현재 대화 경로에 없는 질문입니다.");
		Instant now = Instant.now();
		List<ChatTurn> deleted = path.subList(first, path.size());
		deleted.forEach(turn -> turn.markDeleted(now));
		conversation.moveHeadTo(first == 0 ? null : path.get(first - 1), now);
		// 끝점에서 연속으로 지우므로 무효 구간의 종료 턴은 항상 삭제 범위 안에 있다.
		summaries.deleteEndingAtWithAncestors(memberId, conversationId,
				deleted.stream().map(ChatTurn::getChatTurnId).toList());
	}

	public void deleteConversation(Long memberId, Long conversationId) {
		lock(memberId, conversationId).markDeleted(Instant.now());
	}

	private Conversation find(Long memberId, Long conversationId) {
		requireActive(memberId);
		return conversations.findByMemberIdAndConversationIdAndDeletedAtIsNull(memberId, conversationId).orElseThrow();
	}

	private Conversation lock(Long memberId, Long conversationId) {
		requireActive(memberId);
		return conversations.lockActive(memberId, conversationId).orElseThrow();
	}

	private void requireActive(Long memberId) {
		if (!members.existsByMemberIdAndMemberStatus(memberId, MemberStatus.ACTIVE)) {
			throw new NoSuchElementException();
		}
	}

	private List<ChatTurn> activePath(Conversation conversation) {
		if (conversation.getCurrentTurnId() == null) {
			return List.of();
		}
		List<ChatTurn> path = turns.findActivePath(conversation.getMemberId(), conversation.getConversationId());
		Assert.state(!path.isEmpty() && conversation.getCurrentTurnId().equals(path.getLast().getChatTurnId()),
				"대화 경로가 끊겼습니다.");
		return path;
	}

	private List<TurnRow> checkedTranscript(Conversation conversation) {
		if (conversation.getCurrentTurnId() == null) {
			return List.of();
		}
		List<TurnRow> path = turns.findActiveTranscript(conversation.getMemberId(), conversation.getConversationId());
		Assert.state(!path.isEmpty() && conversation.getCurrentTurnId().equals(path.getLast().getId()),
				"대화 경로가 끊겼습니다.");
		// V1의 성공 요청만 턴과 토큰 수를 가진다. LEFT JOIN으로 누락된 턴도 검사한다.
		Assert.state(path.stream().allMatch(row -> row.getTokenCount() != null), "대화 경로에 성공 요청이 누락되었습니다.");
		return path;
	}

	private History history(Conversation conversation) {
		List<TurnRow> path = checkedTranscript(conversation);
		if (path.isEmpty()) {
			return new History(null, List.of());
		}
		var files = new HashMap<Long, List<StoredFile>>();
		for (Attachment file : attachments.findActiveAttachments(conversation.getMemberId(),
				conversation.getConversationId())) {
			files.computeIfAbsent(file.getChatTurnId(), id -> new ArrayList<>())
				.add(new StoredFile(file.getAttachmentId(), file.getFileName(), file.getFileContent()));
		}
		return new History(conversation.getCurrentTurnId(),
				path.stream()
					.map(row -> new Turn(row.getId(), row.getQuestion(), row.getAnswer(),
							files.getOrDefault(row.getId(), List.of()), row.getTokenCount(), row.getModel(),
							ProviderType.valueOf(row.getProvider())))
					.toList());
	}

	private static void requireName(String value, int maxLength) {
		requireText(value);
		Assert.isTrue(!value.isBlank() && value.codePointCount(0, value.length()) <= maxLength,
				"이름이 비었거나 허용 길이를 초과했습니다.");
	}

	private static void requireText(String text) {
		Assert.isTrue(text != null && text.indexOf('\0') < 0, "저장할 수 없는 텍스트입니다.");
	}

	public record FileInput(String name, String content) {

		@Override
		public String toString() {
			return "FileInput";
		}

	}

	public record Question(String text, List<FileInput> files) {

		public Question {
			Assert.notNull(files, "첨부 목록이 필요합니다.");
			Assert.noNullElements(files, "첨부가 비어 있습니다.");
			files = List.copyOf(files);
		}

		@Override
		public String toString() {
			return "Question";
		}

	}

	public record StoredFile(Long id, String name, String content) {

		@Override
		public String toString() {
			return "StoredFile";
		}

	}

	public record Turn(Long id, String question, String answer, List<StoredFile> files, int tokenCount, String model,
			ProviderType provider) {

		public Turn {
			files = List.copyOf(files);
		}

		@Override
		public String toString() {
			return "Turn";
		}

	}

	public record History(Long headId, List<Turn> turns) {

		public History {
			turns = List.copyOf(turns);
		}

	}

	public record DisplayFile(Long id, String name) {

		@Override
		public String toString() {
			return "DisplayFile";
		}

	}

	public record DisplayTurn(Long id, String question, String answer, List<DisplayFile> files) {

		public DisplayTurn {
			files = List.copyOf(files);
		}

		@Override
		public String toString() {
			return "DisplayTurn";
		}

	}

	public record Transcript(Long headId, List<DisplayTurn> turns) {

		public Transcript {
			turns = List.copyOf(turns);
		}

	}

	public record Completion(RequestStatus status, DisplayTurn turn) {

		@Override
		public String toString() {
			return "Completion";
		}

	}

	public static final class StaleConversationException extends RuntimeException {

		private static final long serialVersionUID = 1L;

	}

	public static final class StaleRevisionTargetException extends IllegalArgumentException {

		private static final long serialVersionUID = 1L;

		StaleRevisionTargetException(String message) {
			super(message);
		}

	}

	// 서버 안에서만 보관한다. 추론이 끝날 때 클라이언트가 대화나 수정 대상을 바꿀 수 없어야 한다.
	public static final class Attempt {

		private final Long memberId;

		private final Long conversationId;

		private final Long headId;

		private final Instant updatedAt;

		private final Long requestId;

		private final History history;

		private final Question question;

		private final Set<Long> removed;

		private Attempt(Conversation conversation, Long requestId, History history, Question question,
				Set<Long> removed) {
			this.memberId = conversation.getMemberId();
			this.conversationId = conversation.getConversationId();
			this.headId = conversation.getCurrentTurnId();
			this.updatedAt = conversation.getUpdatedAt();
			this.requestId = requestId;
			this.history = history;
			this.question = question;
			this.removed = removed;
		}

		private boolean matches(Conversation conversation) {
			// 새 턴을 추가했다 지우면 끝점이 다시 같아질 수 있다.
			return Objects.equals(headId, conversation.getCurrentTurnId())
					&& updatedAt.equals(conversation.getUpdatedAt());
		}

		public Long requestId() {
			return requestId;
		}

		public History history() {
			return history;
		}

		public Question question() {
			return question;
		}

	}

}
