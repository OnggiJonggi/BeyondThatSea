package beyond.chat;

import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import beyond.global.AuthenticatedMember;
import beyond.global.MemberAuthService;
import beyond.persistence.InferenceRequest.RequestStatus;
import beyond.persistence.Member;
import beyond.persistence.Member.MemberStatus;
import beyond.persistence.MemberRepository;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatAuthAndValidationUnitTests {

	private final ObjectMapper json = new ObjectMapper();

	@Test
	void validatesNulCharactersAndAttachmentNameCodePoints() {
		assertThat(new ChatQuestion("안녕\0", List.of()).valid()).isFalse();
		assertThat(new ChatQuestion("안녕", List.of(new ChatQuestion.Attachment("a\0.txt", "본문"))).valid()).isFalse();
		assertThat(new ChatQuestion("안녕", List.of(new ChatQuestion.Attachment("a.txt", "본문\0"))).valid()).isFalse();
		assertThat(new ChatQuestion("안녕", List.of(new ChatQuestion.Attachment("   ", "본문"))).valid()).isFalse();

		String validEmojiName = "🌊".repeat(251) + ".txt";
		String tooLongEmojiName = "🌊".repeat(252) + ".txt";
		assertThat(validEmojiName.codePointCount(0, validEmojiName.length())).isEqualTo(255);
		assertThat(new ChatQuestion("", List.of(new ChatQuestion.Attachment(validEmojiName, "본문"))).valid()).isTrue();
		assertThat(new ChatQuestion("", List.of(new ChatQuestion.Attachment(tooLongEmojiName, "본문"))).valid())
			.isFalse();

		String formatted = ChatQuestion.formatForModel("질문", List.of(new ChatQuestion.Attachment("a.txt", "내용")));
		assertThat(formatted).isEqualTo("[첨부파일: a.txt]\n내용\n\n[질문]\n질문");
		assertThat(ChatHistory.countTokens("")).isZero();
		assertThat(ChatHistory.countTokens(formatted)).isPositive();
	}

	@Test
	void derivesConversationTitleSafelyByCodePoints() {
		assertThat(PersistentChatBackend.deriveTitle(new ChatQuestion("  첫\n\t질문   입니다  ", List.of())))
			.isEqualTo("첫 질문 입니다");
		assertThat(PersistentChatBackend
			.deriveTitle(new ChatQuestion("   ", List.of(new ChatQuestion.Attachment("  보고서.txt  ", "본문")))))
			.isEqualTo("보고서.txt");
		assertThat(PersistentChatBackend.deriveTitle(new ChatQuestion("   ", List.of()))).isEqualTo("새 대화");

		String sixtyOneEmojis = "🌊".repeat(61);
		String truncated = PersistentChatBackend.deriveTitle(new ChatQuestion(sixtyOneEmojis, List.of()));
		assertThat(truncated.codePointCount(0, truncated.length())).isEqualTo(60);
		assertThat(truncated).isEqualTo("🌊".repeat(60));
	}

	@Test
	void serializesSessionInfoWithoutNullMemberName() throws Exception {
		JsonNode withoutName = json.readTree(json.writeValueAsString(SessionInfo.unauthenticated("csrf-1")));
		assertThat(withoutName.get("authRequired").asBoolean()).isTrue();
		assertThat(withoutName.get("authenticated").asBoolean()).isFalse();
		assertThat(withoutName.has("memberName")).isFalse();

		JsonNode withName = json
			.readTree(json.writeValueAsString(SessionInfo.authenticated(List.of(), "csrf-2", "홍길동", "version")));
		assertThat(withName.get("authenticated").asBoolean()).isTrue();
		assertThat(withName.get("memberName").asString()).isEqualTo("홍길동");

		JsonNode plainMessage = json
			.readTree(json.writeValueAsString(new ChatSession.DisplayMessage("user", "안녕", List.of("a.txt"))));
		assertThat(plainMessage.has("turnId")).isFalse();
		assertThat(plainMessage.has("attachmentItems")).isFalse();

		JsonNode dbUserMessage = json.readTree(json.writeValueAsString(new ChatSession.DisplayMessage("user", "안녕",
				List.of("a.txt"), "turn-token", List.of(new ChatSession.DisplayAttachment("att-token", "a.txt")))));
		assertThat(dbUserMessage.get("turnId").asString()).isEqualTo("turn-token");
		assertThat(dbUserMessage.at("/attachmentItems/0/id").asString()).isEqualTo("att-token");

		JsonNode dbAssistantMessage = json.readTree(json
			.writeValueAsString(new ChatSession.DisplayMessage("assistant", "답변", List.of(), "turn-token", null)));
		assertThat(dbAssistantMessage.get("turnId").asString()).isEqualTo("turn-token");
		assertThat(dbAssistantMessage.has("attachmentItems")).isFalse();
	}

	@Test
	void opaqueIdCodecProtectsSequentialIdsWithAadAndTamperDetection() {
		byte[] key = OpaqueIdCodec.newKey();
		byte[] otherKey = OpaqueIdCodec.newKey();

		String token1 = OpaqueIdCodec.encode(key, "turn", 10L, 20L, 123456L);
		String token2 = OpaqueIdCodec.encode(key, "turn", 10L, 20L, 123456L);
		assertThat(token1).isNotEqualTo(token2).doesNotContain("123456").doesNotContain("=");
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L, token1)).hasValue(123456L);
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L, token2)).hasValue(123456L);
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L,
				OpaqueIdCodec.encode(key, "turn", 10L, 20L, Long.MAX_VALUE)))
			.hasValue(Long.MAX_VALUE);

		// 목적·회원·대화 AAD 불일치 및 키 불일치를 차단한다.
		assertThat(OpaqueIdCodec.decode(key, "attachment", 10L, 20L, token1)).isEmpty();
		assertThat(OpaqueIdCodec.decode(key, "turn", 11L, 20L, token1)).isEmpty();
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 21L, token1)).isEmpty();
		assertThat(OpaqueIdCodec.decode(otherKey, "turn", 10L, 20L, token1)).isEmpty();

		// 위변조·길이 오류·패딩·빈 문자열을 차단한다.
		char flipped = token1.charAt(token1.length() - 1) == 'A' ? 'B' : 'A';
		String tampered = token1.substring(0, token1.length() - 1) + flipped;
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L, tampered)).isEmpty();
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L, token1.substring(0, 10))).isEmpty();
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L, token1 + "=")).isEmpty();
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L, "   ")).isEmpty();
		assertThat(OpaqueIdCodec.decode(key, "turn", 10L, 20L, "123456")).isEmpty();
		assertThatThrownBy(() -> OpaqueIdCodec.encode(key, "turn", 10L, 20L, 0L))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void validatesChatRevisionStructureWithoutPrematurelyBlockingBlankMessage() {
		assertThat(new ChatRevision("turn-1", "", List.of(), List.of()).valid()).isTrue();
		assertThat(new ChatRevision("turn-1", "수정", List.of(new ChatQuestion.Attachment("a.txt", "내용")),
				List.of("att-1", "att-2"))
			.valid()).isTrue();
		assertThat(new ChatRevision("  ", "수정", List.of(), List.of()).valid()).isFalse();
		assertThat(new ChatRevision("turn-1", null, List.of(), List.of()).valid()).isFalse();
		assertThat(new ChatRevision("turn-1", "nul\0", List.of(), List.of()).valid()).isFalse();
		assertThat(new ChatRevision("turn-1", "수정", List.of(new ChatQuestion.Attachment("bad.pdf", "x")), List.of())
			.valid()).isFalse();
		assertThat(new ChatRevision("turn-1", "수정", List.of(), List.of("att-1", "att-1")).valid()).isFalse();
		assertThat(new ChatRevision("turn-1", "수정", List.of(), List.of(" ")).valid()).isFalse();
		assertThat(new ChatRevision("turn-1", "비밀 질문", List.of(), List.of()).toString()).doesNotContain("비밀 질문");
	}

	@Test
	void redactsSensitiveFieldsInChatDtoToString() {
		var attachment = new ChatQuestion.Attachment("secret.txt", "비밀 첨부 본문");
		var question = new ChatQuestion("비밀 질문", List.of(attachment));
		var message = new ChatMessage("user", "비밀 메시지");
		var displayAttachment = new ChatSession.DisplayAttachment("opaque-id", "secret.txt");
		var displayMessage = new ChatSession.DisplayMessage("user", "비밀 대화", List.of("secret.txt"), "turn-id",
				List.of(displayAttachment));
		var sessionInfo = SessionInfo.authenticated(List.of(displayMessage), "csrf-secret", "홍길동", "version-1");

		assertThat(attachment.toString()).doesNotContain("secret.txt", "비밀 첨부 본문");
		assertThat(question.toString()).doesNotContain("비밀 질문", "secret.txt", "비밀 첨부 본문");
		assertThat(message.toString()).doesNotContain("비밀 메시지");
		assertThat(displayAttachment.toString()).doesNotContain("opaque-id", "secret.txt");
		assertThat(displayMessage.toString()).doesNotContain("비밀 대화", "secret.txt", "turn-id");
		assertThat(sessionInfo.toString()).doesNotContain("csrf-secret", "홍길동", "version-1", "비밀 대화");
	}

	@Test
	void authenticatedMemberReflectsStatusAndErasesPassword() {
		var active = new AuthenticatedMember(1L, "user1", "홍길동", MemberStatus.ACTIVE, "secret-hash");
		assertThat(active.isEnabled()).isTrue();
		assertThat(active.isAccountNonLocked()).isTrue();
		assertThat(active.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
		assertThat(active.toString()).doesNotContain("secret-hash", "user1", "홍길동");
		active.eraseCredentials();
		assertThat(active.getPassword()).isNull();

		var inactive = new AuthenticatedMember(2L, "user2", "비활성", MemberStatus.INACTIVE, "hash");
		assertThat(inactive.isEnabled()).isFalse();
		assertThat(inactive.isAccountNonLocked()).isTrue();

		var locked = new AuthenticatedMember(3L, "user3", "잠김", MemberStatus.LOCKED, "hash");
		assertThat(locked.isEnabled()).isFalse();
		assertThat(locked.isAccountNonLocked()).isFalse();
	}

	@Test
	void memberAuthServiceTrimsLoginIdRecordsLoginAndChecksActive() {
		MemberRepository repo = mock(MemberRepository.class);
		var service = new MemberAuthService(repo);
		Instant created = Instant.parse("2026-01-01T00:00:00Z");
		var member = new Member("UserCase", "{bcrypt}hash", "홍길동", created);
		when(repo.findByLoginId("UserCase")).thenReturn(Optional.of(member));
		when(repo.recordLogin(eq(10L), eq(MemberStatus.ACTIVE), any(Instant.class))).thenReturn(1);
		when(repo.existsByMemberIdAndMemberStatus(10L, MemberStatus.ACTIVE)).thenReturn(true);

		var loaded = (AuthenticatedMember) service.loadUserByUsername("  UserCase  ");
		assertThat(loaded.loginId()).isEqualTo("UserCase");
		assertThat(loaded.memberName()).isEqualTo("홍길동");

		assertThatThrownBy(() -> service.loadUserByUsername("   ")).isInstanceOf(UsernameNotFoundException.class);
		assertThatThrownBy(() -> service.loadUserByUsername("usercase")).isInstanceOf(UsernameNotFoundException.class)
			.hasMessageNotContaining("usercase");

		assertThat(service.recordLogin(10L)).isTrue();
		assertThat(service.recordLogin(11L)).isFalse();
		assertThat(service.isActive(10L)).isTrue();
		verify(repo).existsByMemberIdAndMemberStatus(10L, MemberStatus.ACTIVE);
	}

	@Test
	void releasesTurnOnceAfterRecordingFailedSave() {
		var backend = mock(ChatBackend.class);
		var turn = mock(ChatBackend.Turn.class);
		var modal = mock(ModalClient.class);
		var controller = new ChatController(backend, new ChatHistory(modal), modal, Duration.ofSeconds(5));
		var question = new ChatQuestion("질문", List.of());
		when(backend.begin(null, null, question)).thenReturn(ChatBackend.BeginResult.started(turn));
		when(turn.prompt()).thenReturn(question.forModel());
		when(turn.complete(anyList(), anyString(), anyLong())).thenThrow(new IllegalStateException("저장 실패"));

		controller.ask(question, null, null);

		verify(turn, timeout(3000)).finish();
		var order = inOrder(turn);
		order.verify(turn).complete(anyList(), anyString(), anyLong());
		order.verify(turn).fail(eq(RequestStatus.FAILED), anyLong());
		order.verify(turn).finish();
	}

	@Test
	void modalClientThrowsHttpTimeoutExceptionWhenRequestExceedsTimeout() throws Exception {
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/chat/completions", exchange -> {
			try (exchange) {
				exchange.getRequestBody().readAllBytes();
				try {
					Thread.sleep(250);
				}
				catch (InterruptedException ignored) {
					Thread.currentThread().interrupt();
				}
				exchange.getResponseHeaders().set("Location", "/v1/chat/completions?request=1");
				exchange.sendResponseHeaders(303, -1);
			}
		});
		server.start();
		try {
			String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
			var client = new ModalClient(json, baseUrl, "key", "secret", "custom/model", Duration.ofMillis(80));
			assertThat(client.model()).isEqualTo("custom/model");
			assertThatThrownBy(() -> client.stream(List.of(new ChatMessage("user", "안녕")), text -> {
			})).isInstanceOf(HttpTimeoutException.class);
		}
		finally {
			server.stop(0);
		}
	}

}
