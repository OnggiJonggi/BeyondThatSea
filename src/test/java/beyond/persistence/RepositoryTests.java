package beyond.persistence;

import java.time.Instant;

import beyond.persistence.InferenceRequest.ProviderType;
import beyond.persistence.InferenceRequest.RequestStatus;
import beyond.persistence.InferenceRequest.RequestType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("db")
@EnabledIfEnvironmentVariable(named = "BTS_TEST_ISOLATED_DB", matches = "true")
@Transactional
class RepositoryTests {

	private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

	private final EntityManager entityManager;

	private final MemberRepository members;

	private final ConversationRepository conversations;

	private final ChatTurnRepository turns;

	private final AttachmentRepository attachments;

	private final SummaryRepository summaries;

	private final InferenceRequestRepository requests;

	private Long memberId;

	private Long conversationId;

	@Autowired
	RepositoryTests(EntityManager entityManager, MemberRepository members, ConversationRepository conversations,
			ChatTurnRepository turns, AttachmentRepository attachments, SummaryRepository summaries,
			InferenceRequestRepository requests) {
		this.entityManager = entityManager;
		this.members = members;
		this.conversations = conversations;
		this.turns = turns;
		this.attachments = attachments;
		this.summaries = summaries;
		this.requests = requests;
	}

	@BeforeEach
	void createConversation() {
		memberId = members.save(new Member("repository-test", "dummy", "테스트", NOW)).getMemberId();
		conversationId = conversations.save(new Conversation(memberId, "테스트 대화", NOW)).getConversationId();
		reload();
	}

	@Test
	void recordsOnlyActiveLoginWithoutOverwritingMemberChanges() {
		entityManager
			.createNativeQuery(
					"UPDATE beyond.member SET member_name = '변경', password_hash = 'changed' WHERE member_id = ?1")
			.setParameter(1, memberId)
			.executeUpdate();
		Instant login = NOW.plusSeconds(1);
		assertThat(members.recordLogin(memberId, Member.MemberStatus.ACTIVE, login)).isOne();
		entityManager.createNativeQuery("UPDATE beyond.member SET member_status = 'LOCKED' WHERE member_id = ?1")
			.setParameter(1, memberId)
			.executeUpdate();
		assertThat(members.recordLogin(memberId, Member.MemberStatus.ACTIVE, login.plusSeconds(1))).isZero();

		entityManager.clear();
		Member saved = entityManager.find(Member.class, memberId);
		assertThat(saved.getMemberStatus()).isEqualTo(Member.MemberStatus.LOCKED);
		assertThat(saved.getMemberName()).isEqualTo("변경");
		assertThat(saved.getPasswordHash()).isEqualTo("changed");
		assertThat(saved.getLastLoginAt()).isEqualTo(login);
		assertThat(saved.getUpdatedAt()).isEqualTo(login);
	}

	@Test
	void onlyOwnerSeesCurrentRevisionAndOrderedUndeletedAttachments() {
		assertThat(members.findByLoginId("repository-test").orElseThrow().getMemberId()).isEqualTo(memberId);
		Conversation conversation = conversations.lockActive(memberId, conversationId).orElseThrow();
		ChatTurn first = turn(null, null, "첫 질문");
		ChatTurn original = turn(first.getChatTurnId(), null, "원본");
		ChatTurn revision = turn(first.getChatTurnId(), original.getChatTurnId(), "수정");
		attachments.save(new Attachment(original.getChatTurnId(), "old", "원본", 1, NOW));
		attachments.save(new Attachment(revision.getChatTurnId(), "a", "둘", 2, NOW));
		attachments.save(new Attachment(revision.getChatTurnId(), "a", "하나", 1, NOW));
		attachments.save(new Attachment(revision.getChatTurnId(), "b", "삭제", 3, NOW)).markDeleted(NOW);
		conversation.moveHeadTo(revision, NOW);
		reload();

		assertThat(turns.findActivePath(memberId, conversationId)).extracting(ChatTurn::getQuestionContent)
			.containsExactly("첫 질문", "수정");
		assertThat(attachments.findActiveAttachments(memberId, conversationId)).extracting(Attachment::getFileContent)
			.containsExactly("하나", "둘");
		assertThat(conversations.lockActive(-1L, conversationId)).isEmpty();
		assertThat(turns.findActivePath(-1L, conversationId)).isEmpty();
		assertThat(attachments.findActiveAttachments(-1L, conversationId)).isEmpty();

		conversations.lockActive(memberId, conversationId).orElseThrow().markDeleted(NOW);
		reload();
		assertThat(conversations.findByMemberIdAndConversationIdAndDeletedAtIsNull(memberId, conversationId)).isEmpty();
		assertThat(turns.findActivePath(memberId, conversationId)).isEmpty();
		assertThat(attachments.findActiveAttachments(memberId, conversationId)).isEmpty();
	}

	@Test
	void brokenPathDoesNotExposePartialHistory() {
		ChatTurn first = turn(null, null, "첫 질문");
		ChatTurn second = turn(first.getChatTurnId(), null, "두 번째");
		conversations.lockActive(memberId, conversationId).orElseThrow().moveHeadTo(second, NOW);
		attachments.save(new Attachment(second.getChatTurnId(), "a", "첨부", 1, NOW));
		first.markDeleted(NOW);
		reload();

		assertThat(turns.findActivePath(memberId, conversationId)).isEmpty();
		assertThat(attachments.findActiveAttachments(memberId, conversationId)).isEmpty();
	}

	@Test
	void invalidationRemovesAncestorsButPreservesSiblingAndRequestHistory() {
		ChatTurn first = turn(null, null, "첫 질문");
		ChatTurn second = turn(first.getChatTurnId(), null, "두 번째");
		conversations.lockActive(memberId, conversationId).orElseThrow().moveHeadTo(second, NOW);
		Summary left = summary(1, first, first);
		Summary right = summary(1, second, second);
		Summary parent = summary(2, first, second);
		left.attachTo(parent);
		right.attachTo(parent);
		InferenceRequest request = request(RequestType.SUMMARY);
		request.completeSummary(parent, 20, NOW.plusMillis(20));
		reload();

		assertThat(summaries.findActiveRoots(memberId, conversationId)).extracting(Summary::getSummaryId)
			.containsExactly(parent.getSummaryId());
		assertThat(summaries.findActiveRoots(-1L, conversationId)).isEmpty();
		assertThat(summaries.deleteWithAncestors(-1L, conversationId, left.getSummaryId())).isZero();
		assertThat(summaries.deleteWithAncestors(memberId, conversationId, left.getSummaryId())).isEqualTo(2);

		assertThat(summaries.findActiveRoots(memberId, conversationId)).extracting(Summary::getSummaryId)
			.containsExactly(right.getSummaryId());
		InferenceRequest history = requests.findAttempt(memberId, conversationId, request.getInferenceRequestId())
			.orElseThrow();
		assertThat(history.getSummaryId()).isNull();
		assertThat(history.getRequestStatus()).isEqualTo(RequestStatus.SUCCESS);
		assertThat(history.getRequestDurationMs()).isEqualTo(20L);
	}

	@Test
	void failedAttemptStaysSeparateFromSuccessfulRetry() {
		InferenceRequest failed = request(RequestType.CHAT);
		failed.fail(RequestStatus.TIMEOUT, 100, NOW.plusMillis(100));
		InferenceRequest retry = request(RequestType.CHAT);
		ChatTurn result = turn(null, null, "재시도");
		retry.completeChat(result, 42, 10, NOW.plusMillis(10));
		reload();

		assertThat(requests.findAttempt(-1L, conversationId, retry.getInferenceRequestId())).isEmpty();
		InferenceRequest timeout = requests.findAttempt(memberId, conversationId, failed.getInferenceRequestId())
			.orElseThrow();
		assertThat(timeout.getRequestStatus()).isEqualTo(RequestStatus.TIMEOUT);
		assertThat(timeout.getChatTurnId()).isNull();
		InferenceRequest success = requests.findAttempt(memberId, conversationId, retry.getInferenceRequestId())
			.orElseThrow();
		assertThat(success.getChatTurnId()).isEqualTo(result.getChatTurnId());
		assertThat(success.getTokenCount()).isEqualTo(42);
		assertThatThrownBy(() -> success.fail(RequestStatus.CANCELLED, 15, NOW.plusMillis(15)))
			.isInstanceOf(IllegalStateException.class);
	}

	private ChatTurn turn(Long previous, Long original, String question) {
		return turns.save(new ChatTurn(conversationId, previous, original, question, "답변", NOW));
	}

	private InferenceRequest request(RequestType type) {
		return requests.save(new InferenceRequest(conversationId, type, "test-model", ProviderType.MODAL, NOW));
	}

	private Summary summary(int level, ChatTurn start, ChatTurn end) {
		return summaries
			.save(new Summary(conversationId, level, start.getChatTurnId(), end.getChatTurnId(), "요약", 2, NOW));
	}

	private void reload() {
		entityManager.flush();
		entityManager.clear();
	}

}
