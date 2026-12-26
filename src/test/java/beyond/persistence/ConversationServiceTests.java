package beyond.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import beyond.persistence.ConversationService.Attempt;
import beyond.persistence.ConversationService.DisplayFile;
import beyond.persistence.ConversationService.DisplayTurn;
import beyond.persistence.ConversationService.FileInput;
import beyond.persistence.ConversationService.History;
import beyond.persistence.ConversationService.Question;
import beyond.persistence.ConversationService.StoredFile;
import beyond.persistence.ConversationService.Transcript;
import beyond.persistence.ConversationService.Turn;
import beyond.persistence.InferenceRequest.RequestStatus;
import beyond.persistence.InferenceRequest.RequestType;
import beyond.persistence.Member.MemberStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import static beyond.persistence.InferenceRequest.ProviderType.MODAL;
import static beyond.persistence.InferenceRequest.RequestStatus.CANCELLED;
import static beyond.persistence.InferenceRequest.RequestStatus.FAILED;
import static beyond.persistence.InferenceRequest.RequestStatus.PROCESSING;
import static beyond.persistence.InferenceRequest.RequestStatus.SUCCESS;
import static beyond.persistence.InferenceRequest.RequestStatus.TIMEOUT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("db")
@EnabledIfEnvironmentVariable(named = "BTS_TEST_ISOLATED_DB", matches = "true")
class ConversationServiceTests {

	private static final String MODEL = "test-model";

	private static final FileInput FIRST = new FileInput("a.txt", "첫 파일");

	private static final FileInput SECOND = new FileInput("a.txt", "둘째 파일");

	private final ConversationService service;

	private final EntityManager entityManager;

	private final TransactionTemplate transactions;

	private final JdbcTemplate jdbc;

	private Long memberId;

	private Long conversationId;

	@Autowired
	ConversationServiceTests(ConversationService service, EntityManager entityManager, TransactionTemplate transactions,
			JdbcTemplate jdbc) {
		this.service = service;
		this.entityManager = entityManager;
		this.transactions = transactions;
		this.jdbc = jdbc;
	}

	@BeforeEach
	void createConversation() {
		// 별도 트랜잭션에서 실제 커밋을 확인하므로 재실행할 때도 회원이 겹치지 않게 한다.
		memberId = createMember();
		conversationId = service.create(memberId, "테스트 대화");
	}

	@Test
	void commitsOnlyCompletedTurnsAndKeepsOrderedFilesWithIdenticalNames() {
		Attempt attempt = begin("", FIRST, SECOND);
		assertThat(request(attempt).getRequestStatus()).isEqualTo(PROCESSING);
		assertThat(attempt.history()).isEqualTo(new History(null, List.of()));
		assertThat(load()).isEqualTo(attempt.history());

		assertThat(service.complete(attempt, "답변", 123, 16)).isEqualTo(SUCCESS);
		assertThat(service.complete(attempt, "중복", 30, 19)).isEqualTo(SUCCESS);
		assertThat(service.fail(attempt, FAILED, 21)).isEqualTo(SUCCESS);

		InferenceRequest result = request(attempt);
		assertThat(result.getRequestDurationMs()).isEqualTo(16L);
		assertThat(result.getRequestStatus()).isEqualTo(SUCCESS);
		History history = load();
		assertThat(history.headId()).isEqualTo(result.getChatTurnId());
		assertThat(history.turns()).singleElement().satisfies(turn -> {
			assertThat(turn).isEqualTo(new Turn(history.headId(), "", "답변", turn.files(), 123, MODEL, MODAL));
			assertThat(turn.files()).extracting(StoredFile::name).containsExactly("a.txt", "a.txt");
			assertThat(turn.files()).extracting(StoredFile::content).containsExactly("첫 파일", "둘째 파일");
			assertThat(turn.files()).extracting(StoredFile::id).doesNotHaveDuplicates();
		});
		Attempt next = begin("후속 질문");
		assertThat(next.history()).isEqualTo(history);
		service.complete(next, "두 번째 답변", 17, 1);
		assertThat(load().turns()).extracting(Turn::answer).containsExactly("답변", "두 번째 답변");
	}

	@Test
	void transcriptShowsOrderedFileNamesAndIdsWithoutFileContents() {
		Long first = append("첫 질문", FIRST, SECOND);
		Long last = append("다음 질문");
		List<DisplayFile> files = load().turns()
			.getFirst()
			.files()
			.stream()
			.map(file -> new DisplayFile(file.id(), file.name()))
			.toList();

		Transcript transcript = service.transcript(memberId, conversationId);
		assertThat(transcript.headId()).isEqualTo(last);
		assertThat(transcript.turns()).containsExactly(new DisplayTurn(first, "첫 질문", "답변", files),
				new DisplayTurn(last, "다음 질문", "답변", List.of()));
	}

	@Test
	void rejectsForeignReadsWritesRevisionsAndDeletes() {
		Long first = append("원본");
		Long other = createMember();
		var question = new Question("질문", List.of());
		assertThatThrownBy(() -> service.load(other, conversationId)).isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.transcript(other, conversationId)).isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.begin(other, conversationId, first, question, MODEL, MODAL))
			.isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.beginRevision(other, conversationId, first, question, List.of(), MODEL, MODAL))
			.isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.deleteFrom(other, conversationId, first, first))
			.isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.deleteConversation(other, conversationId))
			.isInstanceOf(NoSuchElementException.class);
		assertThat(load().headId()).isEqualTo(first);
	}

	@ParameterizedTest
	@EnumSource(value = MemberStatus.class, names = { "LOCKED", "INACTIVE" })
	void disablingMemberCancelsLateSuccessAndPreservesActualFailure(MemberStatus status) {
		Attempt attempt = begin("첫 질문");
		Attempt failed = begin("실패할 질문");
		jdbc.update("UPDATE beyond.member SET member_status = ? WHERE member_id = ?", status.name(), memberId);
		assertThatThrownBy(() -> service.create(memberId, "대화")).isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(this::load).isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.transcript(memberId, conversationId))
			.isInstanceOf(NoSuchElementException.class);
		assertThat(service.complete(attempt, "답변", 10, 3)).isEqualTo(CANCELLED);
		assertThat(request(attempt).getRequestStatus()).isEqualTo(CANCELLED);
		assertThat(service.fail(failed, FAILED, 4)).isEqualTo(FAILED);
		assertThat(request(failed).getRequestStatus()).isEqualTo(FAILED);
	}

	@ParameterizedTest
	@EnumSource(value = RequestStatus.class, names = { "FAILED", "CANCELLED", "TIMEOUT" })
	void keepsFailureSeparateFromRetryAndIgnoresLateSuccess(RequestStatus failure) {
		Attempt attempt = begin("질문", FIRST);
		assertThat(service.fail(attempt, failure, 12)).isEqualTo(failure);
		assertThat(service.complete(attempt, "늦은 답변", 10, 18)).isEqualTo(failure);
		assertThat(load().turns()).isEmpty();
		append("질문", FIRST);

		InferenceRequest failed = request(attempt);
		assertThat(failed.getRequestStatus()).isEqualTo(failure);
		assertThat(failed.getChatTurnId()).isNull();
		assertThat(failed.getRequestDurationMs()).isEqualTo(12L);
		assertThat(load().turns()).hasSize(1);
	}

	@Test
	void concurrentCompletionsOfTheSameHeadCommitOnlyOneTurn() throws Exception {
		Attempt first = begin("첫 요청");
		Attempt second = begin("둘째 요청");
		var race = completeAlongside(first, () -> service.complete(second, "둘째 답변", 12, 3));
		assertThat(List.of(race.completion(), race.other())).containsExactlyInAnyOrder(SUCCESS, CANCELLED);
		assertThat(request(first).getRequestStatus()).isEqualTo(race.completion());
		assertThat(request(second).getRequestStatus()).isEqualTo(race.other());
		assertThat(load().turns()).hasSize(1);
		assertThat(turnCount()).isOne();
	}

	@Test
	void successAndFailureCallbacksForOneAttemptAgreeOnOneResult() throws Exception {
		Attempt attempt = begin("동시 종료");
		var race = completeAlongside(attempt, () -> service.fail(attempt, TIMEOUT, 30));
		assertThat(race.completion()).isIn(SUCCESS, TIMEOUT).isEqualTo(race.other());
		assertThat(request(attempt).getRequestStatus()).isEqualTo(race.completion());
		assertThat(turnCount()).isEqualTo(race.completion() == SUCCESS ? 1 : 0);
	}

	@Test
	void racingConversationDeletionHidesAnyCommittedResult() throws Exception {
		Attempt attempt = begin("진행 중");
		var race = completeAlongside(attempt, () -> {
			service.deleteConversation(memberId, conversationId);
			return null;
		});
		assertThat(race.completion()).isIn(SUCCESS, CANCELLED);
		assertThat(request(attempt).getRequestStatus()).isEqualTo(race.completion());
		assertThat(turnCount()).isEqualTo(race.completion() == SUCCESS ? 1 : 0);
		assertThatThrownBy(this::load).isInstanceOf(NoSuchElementException.class);
	}

	@Test
	void racingSuffixDeletionRejectsExactlyOneStaleOperation() throws Exception {
		Long first = append("첫 질문");
		Attempt attempt = begin("추가 질문");
		var race = completeAlongside(attempt, () -> {
			try {
				service.deleteFrom(memberId, conversationId, first, first);
				return true;
			}
			catch (IllegalStateException staleHead) {
				return false;
			}
		});
		assertThat(race.completion()).isEqualTo(race.other() ? CANCELLED : SUCCESS);
		assertThat(request(attempt).getRequestStatus()).isEqualTo(race.completion());
		assertThat(load().turns()).hasSize(race.other() ? 0 : 2);
		assertThat(turnCount()).isEqualTo(race.other() ? 1 : 2);
	}

	@Test
	void countsUnicodeCodePointsForTitleAndRejectsNulBeforeWriting() {
		String title = "🌊".repeat(200);
		Long created = service.create(memberId, title);
		assertThat(entityManager.find(Conversation.class, created).getTitle()).isEqualTo(title);
		assertThatThrownBy(() -> service.create(memberId, title + "가")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> begin("질문\0")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> begin("", new FileInput("a.txt", "본문\0")))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(load().turns()).isEmpty();
	}

	@Test
	void rejectsEmptyInputAndRemovingTheLastFileOfAnEmptyQuestion() {
		assertThatThrownBy(() -> begin(" ")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> begin("", new FileInput("a".repeat(256), "")))
			.isInstanceOf(IllegalArgumentException.class);
		Long first = append("", FIRST);
		Long removed = load().turns().getFirst().files().getFirst().id();
		assertThatThrownBy(() -> service.beginRevision(memberId, conversationId, first, new Question("", List.of()),
				List.of(removed), MODEL, MODAL))
			.isInstanceOf(IllegalArgumentException.class);
		assertThat(load().headId()).isEqualTo(first);
	}

	@Test
	void rollsBackInsertedTurnAndFilesWhenResultCannotBeLinked() {
		Attempt attempt = begin("질문", FIRST);
		// 턴과 첨부 삽입 후 completeChat에서 연결을 거부하도록 합성 요청 유형을 바꾼다.
		jdbc.update("UPDATE beyond.inference_request SET request_type = ? WHERE inference_request_id = ?",
				RequestType.SUMMARY.name(), attempt.requestId());
		assertThatThrownBy(() -> service.complete(attempt, "답변", 8, 3)).isInstanceOf(IllegalArgumentException.class);
		assertThat(request(attempt).getRequestStatus()).isEqualTo(PROCESSING);
		assertThat(load()).isEqualTo(new History(null, List.of()));
		assertThat(turnCount()).isZero();
	}

	@Test
	void clockRollbackNeverEndsASuccessOrFailureBeforeItsRequest() {
		Attempt success = begin("성공");
		Attempt failure = begin("실패");
		Timestamp future = Timestamp.from(Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS));
		jdbc.update("UPDATE beyond.inference_request SET requested_at = ? WHERE conversation_id = ?", future,
				conversationId);

		assertThat(service.complete(success, "답변", 10, 2)).isEqualTo(SUCCESS);
		assertThat(service.fail(failure, FAILED, 3)).isEqualTo(FAILED);
		assertThat(request(success).getCompletedAt()).isEqualTo(future.toInstant());
		assertThat(request(failure).getCompletedAt()).isEqualTo(future.toInstant());
	}

	@Test
	void discardsStaleResultsEvenIfDeletingAnInterveningTurnRestoresTheSameHead() {
		Long first = append("처음");
		Instant future = Instant.now().plus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MICROS);
		jdbc.update("UPDATE beyond.conversation SET updated_at = ? WHERE conversation_id = ?", Timestamp.from(future),
				conversationId);
		Attempt slow = begin("이전 요청");
		Long intervening = append("새 요청");
		service.deleteFrom(memberId, conversationId, intervening, intervening);

		assertThat(entityManager.find(Conversation.class, conversationId).getUpdatedAt())
			.isAfterOrEqualTo(future.plus(2, ChronoUnit.MICROS));
		assertThat(service.complete(slow, "늦은 답변", 9, 20)).isEqualTo(CANCELLED);
		assertThat(request(slow).getRequestStatus()).isEqualTo(CANCELLED);
		assertThat(load().headId()).isEqualTo(first);
	}

	@Test
	void deletingConversationHidesHistoryAndTerminatesOutstandingAttempt() {
		Long first = append("원본");
		Attempt attempt = begin("진행 중");
		Attempt timedOut = begin("시간 초과");
		service.deleteConversation(memberId, conversationId);

		assertThatThrownBy(this::load).isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> service.transcript(memberId, conversationId))
			.isInstanceOf(NoSuchElementException.class);
		assertThatThrownBy(() -> begin("새 질문")).isInstanceOf(NoSuchElementException.class);
		assertThat(service.complete(attempt, "늦은 답변", 10, 2)).isEqualTo(CANCELLED);
		assertThat(request(attempt).getRequestStatus()).isEqualTo(CANCELLED);
		assertThat(service.fail(timedOut, TIMEOUT, 300)).isEqualTo(TIMEOUT);
		assertThat(request(timedOut).getRequestStatus()).isEqualTo(TIMEOUT);
		assertThat(entityManager.find(ChatTurn.class, first).getDeletedAt()).isNull();
		assertThat(turnCount()).isOne();
	}

	@Test
	void revisingOnlyTurnStartsWithEmptyHistoryAndPreservesTheOriginal() {
		Long first = append("첫 질문", FIRST);
		Attempt revision = revise(first, load().turns().getFirst().files().getFirst().id());
		assertThat(revision.history()).isEqualTo(new History(null, List.of()));
		assertThat(service.complete(revision, "새 답변", 8, 2)).isEqualTo(SUCCESS);
		History revised = load();
		assertThat(revised.turns()).extracting(Turn::question).containsExactly("수정");
		ChatTurn newFirst = entityManager.find(ChatTurn.class, revised.headId());
		assertThat(newFirst.getPreviousTurnId()).isNull();
		assertThat(newFirst.getRevisedFromTurnId()).isEqualTo(first);
		assertThat(entityManager.find(ChatTurn.class, first).getDeletedAt()).isNull();
	}

	@Test
	void revisionExcludesLastTurnAndRemovesSelectedFilesOnlyAfterSuccess() {
		Long first = append("처음", FIRST);
		History prefix = load();
		Long last = append("원본", FIRST, SECOND);
		History original = load();
		Long removed = original.turns().getLast().files().getFirst().id();
		Long foreign = prefix.turns().getFirst().files().getFirst().id();
		assertThatThrownBy(() -> revise(first, foreign)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> revise(last, foreign)).isInstanceOf(IllegalArgumentException.class);
		Attempt failed = revise(last, removed);
		assertThat(failed.history()).isEqualTo(prefix);
		assertThat(failed.question().files()).containsExactly(SECOND, FIRST);
		service.fail(failed, FAILED, 4);
		assertThat(load()).isEqualTo(original);

		Attempt retry = revise(last, removed);
		assertThat(service.complete(retry, "새 답변", 10, 5)).isEqualTo(SUCCESS);
		assertThat(request(retry).getRequestType()).isEqualTo(RequestType.REGENERATE);
		History revised = load();
		assertThat(revised.turns()).extracting(Turn::question).containsExactly("처음", "수정");
		assertThat(revised.turns().getLast().files()).extracting(StoredFile::content)
			.containsExactly(SECOND.content(), FIRST.content());
		assertThat(entityManager.find(Attachment.class, removed).getDeletedAt()).isNotNull();
		ChatTurn head = entityManager.find(ChatTurn.class, revised.headId());
		assertThat(head.getRevisedFromTurnId()).isEqualTo(last);
		assertThat(head.getPreviousTurnId()).isEqualTo(first);
	}

	@Test
	void deletesOnlyTheActiveSuffixAndKeepsPriorRevisions() {
		Long first = append("남김");
		Long original = append("수정 전", FIRST);
		Attempt revision = revise(original, load().turns().getLast().files().getFirst().id());
		service.complete(revision, "수정 답변", 7, 3);
		Long revised = load().headId();
		Long last = append("삭제할 마지막 턴");
		assertThatThrownBy(() -> service.deleteFrom(memberId, conversationId, revised, first))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.deleteFrom(memberId, conversationId, last, original))
			.isInstanceOf(IllegalArgumentException.class);

		service.deleteFrom(memberId, conversationId, last, revised);
		assertThat(load().turns()).extracting(Turn::id).containsExactly(first);
		assertThat(entityManager.find(ChatTurn.class, original).getDeletedAt()).isNull();
		assertThat(entityManager.find(ChatTurn.class, revised).getDeletedAt()).isNotNull();
		assertThat(entityManager.find(ChatTurn.class, last).getDeletedAt()).isNotNull();
		assertThat(entityManager.find(Conversation.class, conversationId).getLastMessageAt())
			.isEqualTo(entityManager.find(ChatTurn.class, first).getCreatedAt());
		service.deleteFrom(memberId, conversationId, first, first);
		assertThat(load()).isEqualTo(new History(null, List.of()));
		assertThat(entityManager.find(Conversation.class, conversationId).getLastMessageAt()).isNull();
	}

	@Test
	void deletingMultipleTurnsRemovesAllAffectedSummariesAndPromotesTheRemainingSibling() {
		Long first = append("남김");
		Long second = append("삭제1");
		Long third = append("삭제2");
		Long retained = transactions.execute(status -> {
			Summary parent = summary(2, first, third);
			Summary left = summary(1, first, first);
			left.attachTo(parent);
			summary(1, second, second).attachTo(parent);
			summary(1, third, third).attachTo(parent);
			return left.getSummaryId();
		});

		service.deleteFrom(memberId, conversationId, third, second);
		assertThat(jdbc.queryForList("SELECT summary_id FROM beyond.summary WHERE conversation_id = ?", Long.class,
				conversationId))
			.containsExactly(retained);
		assertThat(entityManager.find(Summary.class, retained).getParentSummaryId()).isNull();
	}

	@Test
	void revisionInvalidatesCoveringSummariesButPreservesSiblingAndRequestHistory() {
		Long first = append("첫 질문");
		Long last = append("마지막 질문", FIRST);
		var summaryRequest = transactions.execute(status -> {
			Summary left = summary(1, first, first);
			Summary right = summary(1, last, last);
			Summary parent = summary(2, first, last);
			left.attachTo(parent);
			right.attachTo(parent);
			var request = new InferenceRequest(conversationId, RequestType.SUMMARY, MODEL, MODAL, Instant.now());
			entityManager.persist(request);
			request.completeSummary(parent, 3, Instant.now());
			return request.getInferenceRequestId();
		});

		Attempt revision = revise(last, load().turns().getLast().files().getFirst().id());
		service.complete(revision, "수정 답변", 7, 3);
		assertThat(jdbc.queryForList("SELECT end_turn_id FROM beyond.summary WHERE conversation_id = ?", Long.class,
				conversationId))
			.containsExactly(first);
		InferenceRequest request = entityManager.find(InferenceRequest.class, summaryRequest);
		assertThat(request.getRequestStatus()).isEqualTo(SUCCESS);
		assertThat(request.getSummaryId()).isNull();
	}

	@Test
	void refusesToStartInferenceIfAnAncestorIsDeletedOrAResultIsMissing() {
		Long first = append("첫 질문");
		transactions.executeWithoutResult(status -> {
			var orphan = new ChatTurn(conversationId, first, null, "연결 누락", "답변", Instant.now());
			entityManager.persist(orphan);
			entityManager.find(Conversation.class, conversationId).moveHeadTo(orphan, Instant.now());
		});
		assertThatThrownBy(() -> begin("후속 질문")).isInstanceOf(IllegalStateException.class);
		transactions
			.executeWithoutResult(status -> entityManager.find(ChatTurn.class, first).markDeleted(Instant.now()));
		assertThatThrownBy(this::load).isInstanceOf(IllegalStateException.class);
	}

	private record Race<T>(RequestStatus completion, T other) {
	}

	private <T> Race<T> completeAlongside(Attempt attempt, Callable<T> action) throws Exception {
		var start = new CyclicBarrier(2);
		try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
			var completion = executor.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return service.complete(attempt, "답변", 10, 2);
			});
			var other = executor.submit(() -> {
				start.await(10, TimeUnit.SECONDS);
				return action.call();
			});
			return new Race<>(completion.get(15, TimeUnit.SECONDS), other.get(15, TimeUnit.SECONDS));
		}
	}

	private Long createMember() {
		return transactions.execute(status -> {
			var member = new Member("service-" + UUID.randomUUID(), "dummy", "테스트", Instant.now());
			entityManager.persist(member);
			return member.getMemberId();
		});
	}

	private Attempt begin(String text, FileInput... files) {
		return service.begin(memberId, conversationId, load().headId(), new Question(text, List.of(files)), MODEL,
				MODAL);
	}

	private Attempt revise(Long target, Long removed) {
		return service.beginRevision(memberId, conversationId, target, new Question("수정", List.of(FIRST)),
				List.of(removed), MODEL, MODAL);
	}

	private Long append(String text, FileInput... files) {
		Attempt attempt = begin(text, files);
		assertThat(service.complete(attempt, "답변", 20, 2)).isEqualTo(SUCCESS);
		return request(attempt).getChatTurnId();
	}

	private History load() {
		return service.load(memberId, conversationId);
	}

	private InferenceRequest request(Attempt attempt) {
		return entityManager.find(InferenceRequest.class, attempt.requestId());
	}

	private int turnCount() {
		return jdbc.queryForObject("SELECT count(*) FROM beyond.chat_turn WHERE conversation_id = ?", Integer.class,
				conversationId);
	}

	private Summary summary(int level, Long start, Long end) {
		var summary = new Summary(conversationId, level, start, end, "요약", 4, Instant.now());
		entityManager.persist(summary);
		return summary;
	}

}
