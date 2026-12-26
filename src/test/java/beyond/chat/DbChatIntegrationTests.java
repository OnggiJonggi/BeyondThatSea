package beyond.chat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import beyond.persistence.Member;
import beyond.persistence.Member.MemberStatus;
import beyond.persistence.MemberRepository;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("db")
@EnabledIfEnvironmentVariable(named = "BTS_TEST_ISOLATED_DB", matches = "true")
class DbChatIntegrationTests {

	private static final String COMPLETIONS = "/v1/chat/completions";

	private static final String DEFAULT_ANSWER = """
			data: {"choices":[{"delta":{"role":"assistant","reasoning":"private"}}]}

			data: {"choices":[{"delta":{"content":"안녕"}}]}

			data: {"choices":[{"delta":{"content":" 하세요\\n"}}]}

			data: [DONE]

			""";

	private static HttpServer upstream;

	private final int port;

	private final ObjectMapper json;

	private final JdbcTemplate jdbc;

	private final TransactionTemplate transactions;

	private final MemberRepository members;

	private final PasswordEncoder passwordEncoder;

	private final ConcurrentLinkedQueue<JsonNode> calls = new ConcurrentLinkedQueue<>();

	private String chatVersion = "anonymous";

	private CookieManager cookies;

	private HttpClient browser;

	private volatile CountDownLatch received;

	private volatile CountDownLatch resume;

	private volatile String answer;

	private volatile ExchangeHandler customHandler;

	@Autowired
	DbChatIntegrationTests(@LocalServerPort int port, ObjectMapper json, JdbcTemplate jdbc,
			TransactionTemplate transactions, MemberRepository members, PasswordEncoder passwordEncoder) {
		this.port = port;
		this.json = json;
		this.jdbc = jdbc;
		this.transactions = transactions;
		this.members = members;
		this.passwordEncoder = passwordEncoder;
	}

	@BeforeAll
	static void startUpstream() throws IOException {
		upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		upstream.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		upstream.start();
	}

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("modal.base-url", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
		registry.add("modal.key", () -> "test-key");
		registry.add("modal.secret", () -> "test-secret");
	}

	@BeforeEach
	void resetClientAndMock() {
		cookies = new CookieManager();
		browser = HttpClient.newBuilder().cookieHandler(cookies).build();
		calls.clear();
		received = new CountDownLatch(1);
		resume = new CountDownLatch(0);
		answer = DEFAULT_ANSWER;
		customHandler = null;

		upstream.createContext(COMPLETIONS, exchange -> {
			try (exchange) {
				ExchangeHandler handler = customHandler;
				if (handler != null) {
					handler.handle(exchange);
					return;
				}
				calls.add(json.readTree(exchange.getRequestBody()));
				received.countDown();
				try {
					resume.await(10, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					return;
				}
				exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
				exchange.sendResponseHeaders(200, 0);
				exchange.getResponseBody().write(answer.getBytes(StandardCharsets.UTF_8));
			}
		});
	}

	@AfterEach
	void clearMock() {
		upstream.removeContext(COMPLETIONS);
		browser.close();
	}

	@AfterAll
	static void stopUpstream() {
		upstream.stop(0);
	}

	@Test
	void requiresAuthBlocksInvalidAccountsAndRotatesSessionAndCsrfOnLogin() throws Exception {
		TestMember active = createMember("홍길동", MemberStatus.ACTIVE);
		TestMember inactive = createMember("비활성", MemberStatus.INACTIVE);
		TestMember locked = createMember("잠김", MemberStatus.LOCKED);

		JsonNode initial = session();
		assertThat(initial.get("authRequired").asBoolean()).isTrue();
		assertThat(initial.get("authenticated").asBoolean()).isFalse();
		assertThat(initial.get("messages").size()).isZero();
		assertThat(initial.has("memberName")).isFalse();
		String beforeCsrf = initial.get("csrfToken").asString();
		String beforeSessionId = sessionCookieValue();
		assertThat(beforeSessionId).isNotBlank();

		// 미인증 상태에서는 보호된 API를 401로 차단한다.
		assertThat(send(chat(beforeCsrf, Map.of("message", "질문"))).statusCode()).isEqualTo(401);
		assertThat(send(newSession(beforeCsrf)).statusCode()).isEqualTo(401);
		assertThat(send(logout(beforeCsrf)).statusCode()).isEqualTo(401);

		// 공백·누락은 400, 잘못된 비밀번호·존재하지 않는 계정·비활성·잠김 계정은 같은 401 응답으로 차단한다.
		assertThat(send(login(beforeCsrf, "  ", active.password())).statusCode()).isEqualTo(400);
		assertThat(send(login(beforeCsrf, active.loginId(), "  ")).statusCode()).isEqualTo(400);

		var wrongPassword = send(login(beforeCsrf, active.loginId(), "wrong-password"));
		var missingAccount = send(login(beforeCsrf, "missing-" + UUID.randomUUID(), active.password()));
		var inactiveLogin = send(login(beforeCsrf, inactive.loginId(), inactive.password()));
		var lockedLogin = send(login(beforeCsrf, locked.loginId(), locked.password()));
		assertThat(wrongPassword.statusCode()).isEqualTo(401);
		assertThat(missingAccount.statusCode()).isEqualTo(401);
		assertThat(inactiveLogin.statusCode()).isEqualTo(401);
		assertThat(lockedLogin.statusCode()).isEqualTo(401);
		assertThat(wrongPassword.body()).isEqualTo(missingAccount.body())
			.isEqualTo(inactiveLogin.body())
			.isEqualTo(lockedLogin.body())
			.doesNotContain(active.loginId(), active.password());

		// 정상 로그인 시 앞뒤 공백을 제거해 인증하고 세션 ID·CSRF 토큰을 교체하며 last_login_at을 기록한다.
		var success = send(login(beforeCsrf, "  " + active.loginId() + "  ", active.password()));
		assertThat(success.statusCode()).isEqualTo(200);
		JsonNode loggedIn = json.readTree(success.body());
		assertThat(loggedIn.get("authRequired").asBoolean()).isTrue();
		assertThat(loggedIn.get("authenticated").asBoolean()).isTrue();
		assertThat(loggedIn.get("memberName").asString()).isEqualTo("홍길동");
		assertThat(loggedIn.get("messages").size()).isZero();
		String afterCsrf = loggedIn.get("csrfToken").asString();
		String afterSessionId = sessionCookieValue();
		assertThat(afterCsrf).isNotBlank().isNotEqualTo(beforeCsrf);
		assertThat(afterSessionId).isNotBlank().isNotEqualTo(beforeSessionId);
		assertThat(send(chat(beforeCsrf, Map.of("message", "이전 토큰"))).statusCode()).isEqualTo(403);

		Instant lastLoginAt = jdbc.queryForObject("SELECT last_login_at FROM beyond.member WHERE member_id = ?",
				Instant.class, active.memberId());
		assertThat(lastLoginAt).isNotNull();
	}

	@Test
	void commitsTurnBeforeDoneEventRestoresNamesOnlyAndSendsAttachmentContentOnFollowUp() throws Exception {
		TestMember member = createMember("김철수", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		assertThat(send(chat(csrf, Map.of("message", "nul\0text"))).statusCode()).isEqualTo(400);

		var files = List.of(Map.of("name", "표.CSV", "content", "a,b\n1,2"),
				Map.of("name", "note.txt", "content", "합성 첨부 본문"));
		var streamResponse = browser.send(chat(csrf, Map.of("message", "첫 질문", "attachments", files)),
				BodyHandlers.ofInputStream());
		assertThat(streamResponse.statusCode()).isEqualTo(200);

		var committedOnDone = new AtomicReference<Map<String, Object>>();
		try (var reader = new BufferedReader(new InputStreamReader(streamResponse.body(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				if ("event:done".equals(line)) {
					// done 이벤트를 받은 즉시 DB 조회 시점에 이미 커밋되어 있어야 한다.
					committedOnDone.set(jdbc.queryForMap("""
							SELECT c.conversation_id, c.current_turn_id, t.question_content, t.answer_content,
							       r.request_status, r.token_count, r.request_duration_ms, r.completed_at,
							       r.model_name, r.provider_type
							FROM beyond.conversation c
							JOIN beyond.chat_turn t ON t.chat_turn_id = c.current_turn_id
							JOIN beyond.inference_request r ON r.chat_turn_id = t.chat_turn_id
							WHERE c.member_id = ?
							""", member.memberId()));
					break;
				}
			}
		}

		assertThat(committedOnDone.get()).isNotNull();
		Map<String, Object> row = committedOnDone.get();
		assertThat(row.get("question_content")).isEqualTo("첫 질문");
		assertThat(row.get("answer_content")).isEqualTo("안녕 하세요\n");
		assertThat(row.get("request_status")).isEqualTo("SUCCESS");
		assertThat(((Number) row.get("token_count")).intValue()).isPositive();
		assertThat(((Number) row.get("request_duration_ms")).longValue()).isGreaterThanOrEqualTo(0L);
		assertThat(row.get("completed_at")).isNotNull();
		assertThat(row.get("model_name")).isEqualTo("openai/gpt-oss-20b");
		assertThat(row.get("provider_type")).isEqualTo("MODAL");

		Long turnId = ((Number) row.get("current_turn_id")).longValue();
		List<Map<String, Object>> storedAttachments = jdbc.queryForList("""
				SELECT file_name, file_content, display_order
				FROM beyond.attachment
				WHERE chat_turn_id = ?
				ORDER BY display_order
				""", turnId);
		assertThat(storedAttachments).hasSize(2);
		assertThat(storedAttachments.get(0).get("file_name")).isEqualTo("표.CSV");
		assertThat(storedAttachments.get(0).get("file_content")).isEqualTo("a,b\n1,2");
		assertThat(storedAttachments.get(1).get("file_name")).isEqualTo("note.txt");
		assertThat(storedAttachments.get(1).get("file_content")).isEqualTo("합성 첨부 본문");

		// GET /api/session 복원 시 첨부 파일명만 노출하고 본문은 노출하지 않는다.
		JsonNode restored = session();
		assertThat(restored.get("authenticated").asBoolean()).isTrue();
		assertThat(restored.get("memberName").asString()).isEqualTo("김철수");
		assertThat(restored.get("messages").size()).isEqualTo(2);
		assertThat(restored.at("/messages/0/attachments/0").asString()).isEqualTo("표.CSV");
		assertThat(restored.at("/messages/0/attachments/1").asString()).isEqualTo("note.txt");
		assertThat(restored.toString()).doesNotContain("a,b\\n1,2", "합성 첨부 본문");

		// 후속 질문 모델 요청에는 이전 턴의 첨부 본문이 포함된다.
		calls.clear();
		var followUp = send(chat(csrf, Map.of("message", "후속 질문")));
		assertThat(followUp.statusCode()).isEqualTo(200);
		assertThat(followUp.body()).contains("event:done");
		assertThat(calls).hasSize(1);
		JsonNode messages = calls.remove().get("messages");
		assertThat(messages.size()).isEqualTo(3);
		assertThat(messages.at("/0/content").asString()).contains("표.CSV", "a,b\n1,2", "note.txt", "합성 첨부 본문", "첫 질문");
		assertThat(messages.at("/1/role").asString()).isEqualTo("assistant");
		assertThat(messages.at("/1/content").asString()).isEqualTo("안녕 하세요\n");
		assertThat(messages.at("/2/content").asString()).isEqualTo("후속 질문");
	}

	@Test
	void rejectsStaleVersionsBeforeCreatingAnAttemptOrCallingTheModel() throws Exception {
		TestMember member = createMember("버전 검사", MemberStatus.ACTIVE);
		String csrf = loginAs(member);
		var staleEmpty = chat(csrf, Map.of("message", "빈 화면에서 작성"));
		assertThat(send(chat(csrf, Map.of("message", "첫 질문"))).body()).contains("event:done");
		var staleHead = chat(csrf, Map.of("message", "이전 화면에서 작성"));
		assertThat(send(chat(csrf, Map.of("message", "둘째 질문"))).body()).contains("event:done");
		assertThat(send(staleHead).statusCode()).isEqualTo(409);
		assertThat(send(staleEmpty).statusCode()).isEqualTo(409);
		assertThat(send(newSession(csrf)).statusCode()).isEqualTo(200);
		assertThat(send(staleHead).statusCode()).isEqualTo(409);
		assertThat(send(staleEmpty).statusCode()).isEqualTo(409);
		assertThat(calls).hasSize(2);
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM beyond.inference_request r JOIN beyond.conversation c USING (conversation_id)
				WHERE c.member_id = ?
				""", Integer.class, member.memberId())).isEqualTo(2);
		assertThat(session().get("messages").size()).isZero();
	}

	@Test
	void reusesSummaryForFollowUpAndRevisionAndClearsItOnReset() throws Exception {
		String csrf = loginAs(createMember("요약 검사", MemberStatus.ACTIVE));
		assertThat(send(chat(csrf, Map.of("message", " x".repeat(8192)))).body()).contains("event:done");
		calls.clear();
		assertThat(send(chat(csrf, Map.of("message", "후속 질문"))).body()).contains("event:done");
		assertThat(calls).hasSize(2);
		calls.clear();
		assertThat(send(revise(csrf, Map.of("targetTurnId", chatVersion, "message", "수정 질문"))).body())
			.contains("event:done");
		assertThat(calls).hasSize(1);
		assertThat(calls.remove().at("/messages/0/content").asString()).contains("이전 대화 요약");
		assertThat(send(chat(csrf, Map.of("message", "다음 질문"))).body()).contains("event:done");
		assertThat(calls).hasSize(1);
		assertThat(calls.remove().get("messages").toString()).contains("이전 대화 요약", "수정 질문").doesNotContain("후속 질문");
		assertThat(send(newSession(csrf)).statusCode()).isEqualTo(200);
		assertThat(send(chat(csrf, Map.of("message", "새 질문"))).body()).contains("event:done");
		assertThat(calls.remove().get("messages").size()).isOne();
	}

	@Test
	void newSessionKeepsLoginCreatesNewConversationAndLogoutInvalidatesSession() throws Exception {
		TestMember member = createMember("이영희", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		assertThat(send(chat(csrf, Map.of("message", "첫 대화 질문"))).body()).contains("event:done");
		Long firstConversationId = jdbc.queryForObject(
				"SELECT conversation_id FROM beyond.conversation WHERE member_id = ?", Long.class, member.memberId());

		var resetResponse = send(newSession(csrf));
		assertThat(resetResponse.statusCode()).isEqualTo(200);
		JsonNode reset = json.readTree(resetResponse.body());
		assertThat(reset.get("authRequired").asBoolean()).isTrue();
		assertThat(reset.get("authenticated").asBoolean()).isTrue();
		assertThat(reset.get("memberName").asString()).isEqualTo("이영희");
		assertThat(reset.get("messages").size()).isZero();
		String keptCsrf = reset.get("csrfToken").asString();

		calls.clear();
		assertThat(send(chat(keptCsrf, Map.of("message", "둘째 대화 질문"))).body()).contains("event:done");
		assertThat(calls.remove().get("messages").size()).isEqualTo(1);

		List<Long> conversationIds = jdbc.queryForList(
				"SELECT conversation_id FROM beyond.conversation WHERE member_id = ? AND deleted_at IS NULL ORDER BY conversation_id",
				Long.class, member.memberId());
		assertThat(conversationIds).hasSize(2);
		assertThat(conversationIds.get(0)).isEqualTo(firstConversationId);
		assertThat(conversationIds.get(1)).isNotEqualTo(firstConversationId);
		Integer firstTurns = jdbc.queryForObject("SELECT count(*) FROM beyond.chat_turn WHERE conversation_id = ?",
				Integer.class, firstConversationId);
		assertThat(firstTurns).isOne();

		// 로그아웃 시 세션을 무효화하고 새 CSRF 토큰으로 미인증 상태를 반환한다.
		var logoutResponse = send(logout(keptCsrf));
		assertThat(logoutResponse.statusCode()).isEqualTo(200);
		JsonNode loggedOut = json.readTree(logoutResponse.body());
		assertThat(loggedOut.get("authRequired").asBoolean()).isTrue();
		assertThat(loggedOut.get("authenticated").asBoolean()).isFalse();
		assertThat(loggedOut.has("memberName")).isFalse();
		String afterLogoutCsrf = loggedOut.get("csrfToken").asString();

		assertThat(send(chat(afterLogoutCsrf, Map.of("message", "로그아웃 후"))).statusCode()).isEqualTo(401);
		assertThat(send(newSession(afterLogoutCsrf)).statusCode()).isEqualTo(401);
		assertThat(session().get("authenticated").asBoolean()).isFalse();
	}

	@Test
	void recordsFailedAttemptWithoutTurnOnUpstreamErrorAndAllowsRetry() throws Exception {
		TestMember member = createMember("박민수", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		answer = "data: {\"error\":{\"message\":\"sensitive-upstream-error\"}}\n\n";
		var failed = send(chat(csrf, Map.of("message", "실패 테스트")));
		assertThat(failed.statusCode()).isEqualTo(200);
		assertThat(failed.body()).contains("event:error").doesNotContain("sensitive-upstream-error", "event:done");

		Long conversationId = jdbc.queryForObject("SELECT conversation_id FROM beyond.conversation WHERE member_id = ?",
				Long.class, member.memberId());
		Map<String, Object> failedRequest = jdbc.queryForMap(
				"SELECT request_status, completed_at, chat_turn_id FROM beyond.inference_request WHERE conversation_id = ?",
				conversationId);
		assertThat(failedRequest.get("request_status")).isEqualTo("FAILED");
		assertThat(failedRequest.get("completed_at")).isNotNull();
		assertThat(failedRequest.get("chat_turn_id")).isNull();
		assertThat(turnCount(conversationId)).isZero();

		answer = DEFAULT_ANSWER;
		var retried = send(chat(csrf, Map.of("message", "재시도 질문")));
		assertThat(retried.statusCode()).isEqualTo(200);
		assertThat(retried.body()).contains("event:done");
		assertThat(turnCount(conversationId)).isOne();
		List<String> statuses = jdbc.queryForList(
				"SELECT request_status FROM beyond.inference_request WHERE conversation_id = ? ORDER BY inference_request_id",
				String.class, conversationId);
		assertThat(statuses).containsExactly("FAILED", "SUCCESS");
	}

	@Test
	void recordsCancelledAttemptWhenClientDisconnectsMidStreamAndAllowsRetry() throws Exception {
		TestMember member = createMember("정수진", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		var clientClosed = new CountDownLatch(1);
		customHandler = exchange -> {
			exchange.getRequestBody().readAllBytes();
			exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
			exchange.sendResponseHeaders(200, 0);
			var out = exchange.getResponseBody();
			out.write("data: {\"choices\":[{\"delta\":{\"content\":\"첫 \"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
			out.flush();
			try {
				clientClosed.await(5, TimeUnit.SECONDS);
				for (int i = 0; i < 10; i++) {
					out.write(("data: {\"choices\":[{\"delta\":{\"content\":\"조각" + i + "\"}}]}\n\n")
						.getBytes(StandardCharsets.UTF_8));
					out.flush();
					Thread.sleep(25);
				}
			}
			catch (IOException ignored) {
				// 클라이언트가 끊어 업스트림 스트림이 닫힌 정상 경로다.
			}
			catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		};

		String body = json.writeValueAsString(Map.of("message", "중단 테스트"));
		byte[] bodyBytes = body.getBytes(StandardCharsets.UTF_8);
		String cookieHeader = "JSESSIONID=" + sessionCookieValue();
		try (var socket = new Socket("127.0.0.1", port)) {
			// 소켓을 즉시 RST로 닫아 스트리밍 중 클라이언트 연결 해제를 결정적으로 재현한다.
			socket.setSoLinger(true, 0);
			var out = socket.getOutputStream();
			String rawRequest = "POST /api/chat HTTP/1.1\r\n" + "Host: 127.0.0.1:" + port + "\r\n"
					+ "Content-Type: application/json\r\n" + "Content-Length: " + bodyBytes.length + "\r\n" + "Cookie: "
					+ cookieHeader + "\r\nX-Chat-Version: " + chatVersion + "\r\n" + "X-CSRF-TOKEN: " + csrf
					+ "\r\n\r\n";
			out.write(rawRequest.getBytes(StandardCharsets.UTF_8));
			out.write(bodyBytes);
			out.flush();

			var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.contains("첫 ")) {
					break;
				}
			}
		}
		clientClosed.countDown();

		Long conversationId = awaitSingleConversationId(member.memberId());
		Map<String, Object> cancelled = awaitFinishedRequest(conversationId);
		assertThat(cancelled.get("request_status")).isEqualTo("CANCELLED");
		assertThat(cancelled.get("completed_at")).isNotNull();
		assertThat(cancelled.get("chat_turn_id")).isNull();
		assertThat(turnCount(conversationId)).isZero();

		customHandler = null;
		var retry = send(chat(csrf, Map.of("message", "재요청")));
		assertThat(retry.statusCode()).isEqualTo(200);
		assertThat(retry.body()).contains("event:done");
		assertThat(turnCount(conversationId)).isOne();
	}

	@Test
	void reloginIsolatesTheNewChatWhileAnEarlierAnswerFinishes() throws Exception {
		TestMember first = createMember("이전 세션", MemberStatus.ACTIVE);
		TestMember second = createMember("새 세션", MemberStatus.ACTIVE);
		String csrf = loginAs(first);
		resume = new CountDownLatch(1);
		var old = browser.sendAsync(chat(csrf, Map.of("message", "이전 질문")), BodyHandlers.ofString());
		String newCsrf;
		try {
			assertThat(received.await(5, TimeUnit.SECONDS)).isTrue();
			newCsrf = loginAs(second);
			assertThat(session().get("messages").size()).isZero();
		}
		finally {
			resume.countDown();
		}
		old.join();
		assertThat(send(chat(newCsrf, Map.of("message", "새 질문"))).body()).contains("event:done");
		assertThat(session().get("messages").toString()).contains("새 질문").doesNotContain("이전 질문");
	}

	@Test
	void rejectsConcurrentRequestsWithConflictAndCancelsWhenMemberDeactivatedMidInference() throws Exception {
		TestMember member = createMember("최유리", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		// 1) 동일 세션 동시 요청과 새 대화 시작은 409로 거절한다.
		resume = new CountDownLatch(1);
		var first = browser.sendAsync(chat(csrf, Map.of("message", "동시 요청 테스트")), BodyHandlers.ofString());
		try {
			assertThat(received.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(send(chat(csrf, Map.of("message", "중복 요청"))).statusCode()).isEqualTo(409);
			assertThat(send(newSession(csrf)).statusCode()).isEqualTo(409);
		}
		finally {
			resume.countDown();
		}
		assertThat(first.join().body()).contains("event:done");
		session();

		// 2) 추론 중 회원이 비활성화되면 CANCELLED와 event:error로 종료하고 이후 요청을 401로 차단한다.
		received = new CountDownLatch(1);
		resume = new CountDownLatch(1);
		var inFlight = browser.sendAsync(chat(csrf, Map.of("message", "비활성화 중 요청")), BodyHandlers.ofString());
		try {
			assertThat(received.await(5, TimeUnit.SECONDS)).isTrue();
			jdbc.update("UPDATE beyond.member SET member_status = ? WHERE member_id = ?", MemberStatus.INACTIVE.name(),
					member.memberId());
		}
		finally {
			resume.countDown();
		}
		var result = inFlight.join();
		assertThat(result.statusCode()).isEqualTo(200);
		assertThat(result.body()).contains("event:error").doesNotContain("event:done");

		Long conversationId = jdbc.queryForObject("SELECT conversation_id FROM beyond.conversation WHERE member_id = ?",
				Long.class, member.memberId());
		List<Map<String, Object>> allRequests = jdbc.queryForList(
				"SELECT request_status, completed_at, chat_turn_id FROM beyond.inference_request WHERE conversation_id = ? ORDER BY inference_request_id",
				conversationId);
		assertThat(allRequests).hasSize(2);
		assertThat(allRequests.get(0).get("request_status")).isEqualTo("SUCCESS");
		assertThat(allRequests.get(1).get("request_status")).isEqualTo("CANCELLED");
		assertThat(allRequests.get(1).get("completed_at")).isNotNull();
		assertThat(allRequests.get(1).get("chat_turn_id")).isNull();
		assertThat(turnCount(conversationId)).isOne();

		assertThat(send(chat(csrf, Map.of("message", "비활성화 후 요청"))).statusCode()).isEqualTo(401);
		assertThat(session().get("authenticated").asBoolean()).isFalse();
	}

	@Test
	void revisesLastTurnWithSelectedAttachmentsAndSupportsConsecutiveRevision() throws Exception {
		TestMember member = createMember("한지민", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		var firstFiles = List.of(Map.of("name", "first.txt", "content", "첫 첨부 본문"));
		assertThat(send(chat(csrf, Map.of("message", "1번 질문", "attachments", firstFiles))).body())
			.contains("event:done");
		var secondFiles = List.of(Map.of("name", "a.txt", "content", "첫째 a"),
				Map.of("name", "a.txt", "content", "둘째 a"));
		assertThat(send(chat(csrf, Map.of("message", "원래 2번 질문", "attachments", secondFiles))).body())
			.contains("event:done");

		Long conversationId = jdbc.queryForObject("SELECT conversation_id FROM beyond.conversation WHERE member_id = ?",
				Long.class, member.memberId());
		List<Long> originalTurnIds = jdbc.queryForList(
				"SELECT chat_turn_id FROM beyond.chat_turn WHERE conversation_id = ? ORDER BY chat_turn_id", Long.class,
				conversationId);
		assertThat(originalTurnIds).hasSize(2);
		Long firstTurnId = originalTurnIds.get(0);
		Long originalSecondTurnId = originalTurnIds.get(1);

		JsonNode restoredBefore = session();
		assertThat(restoredBefore.get("messages").size()).isEqualTo(4);
		JsonNode secondUser = restoredBefore.at("/messages/2");
		String secondTurnToken = secondUser.get("turnId").asString();
		assertThat(secondTurnToken).isNotBlank().isNotEqualTo(String.valueOf(originalSecondTurnId));
		assertThat(restoredBefore.at("/messages/3/turnId").asString()).isNotBlank();
		assertThat(restoredBefore.at("/messages/3").has("attachmentItems")).isFalse();
		assertThat(secondUser.get("attachmentItems").size()).isEqualTo(2);
		String removedAttachmentToken = secondUser.at("/attachmentItems/0/id").asString();
		String keptAttachmentToken = secondUser.at("/attachmentItems/1/id").asString();
		assertThat(removedAttachmentToken).isNotBlank().isNotEqualTo(keptAttachmentToken);

		// 첫 번째 a.txt만 제거하고 c.txt를 추가해 마지막 질문을 수정한다.
		calls.clear();
		answer = """
				data: {"choices":[{"delta":{"content":"수정 답변\\n"}}]}

				data: [DONE]

				""";
		var reviseBody = Map.of("targetTurnId", secondTurnToken, "message", "수정된 2번 질문", "attachments",
				List.of(Map.of("name", "c.txt", "content", "새 c 본문")), "removedAttachmentIds",
				List.of(removedAttachmentToken));
		var streamResponse = browser.send(revise(csrf, reviseBody), BodyHandlers.ofInputStream());
		assertThat(streamResponse.statusCode()).isEqualTo(200);

		var donePayload = new AtomicReference<JsonNode>();
		var committedOnDone = new AtomicReference<Map<String, Object>>();
		try (var reader = new BufferedReader(new InputStreamReader(streamResponse.body(), StandardCharsets.UTF_8))) {
			String line;
			boolean sawDoneEvent = false;
			while ((line = reader.readLine()) != null) {
				if ("event:done".equals(line)) {
					sawDoneEvent = true;
				}
				else if (sawDoneEvent && line.startsWith("data:")) {
					donePayload.set(json.readTree(line.substring("data:".length()).strip()));
					committedOnDone.set(jdbc.queryForMap("""
							SELECT c.current_turn_id, t.previous_turn_id, t.revised_from_turn_id,
							       t.question_content, t.answer_content,
							       r.request_type, r.request_status, r.token_count, r.completed_at
							FROM beyond.conversation c
							JOIN beyond.chat_turn t ON t.chat_turn_id = c.current_turn_id
							JOIN beyond.inference_request r ON r.chat_turn_id = t.chat_turn_id
							WHERE c.conversation_id = ?
							""", conversationId));
					break;
				}
			}
		}

		// 모델 입력에는 1번 턴(첨부 포함)과 수정된 2번 질문(남은 a.txt + c.txt)만 전달되고, 원래 2번 턴과 제거 첨부는 제외된다.
		assertThat(calls).hasSize(1);
		JsonNode modelMessages = calls.remove().get("messages");
		assertThat(modelMessages.size()).isEqualTo(3);
		assertThat(modelMessages.at("/0/content").asString()).contains("first.txt", "첫 첨부 본문", "1번 질문");
		assertThat(modelMessages.at("/1/content").asString()).isEqualTo("안녕 하세요\n");
		assertThat(modelMessages.at("/2/content").asString()).contains("a.txt", "둘째 a", "c.txt", "새 c 본문", "수정된 2번 질문")
			.doesNotContain("첫째 a", "원래 2번 질문");

		// done 이벤트 응답과 커밋된 DB 상태를 검증한다.
		assertThat(donePayload.get()).isNotNull();
		String revisedTurnToken = donePayload.get().get("turnId").asString();
		assertThat(revisedTurnToken).isNotBlank().isNotEqualTo(secondTurnToken);
		assertThat(donePayload.get().get("attachmentItems").size()).isEqualTo(2);
		assertThat(donePayload.get().at("/attachmentItems/0/name").asString()).isEqualTo("a.txt");
		assertThat(donePayload.get().at("/attachmentItems/1/name").asString()).isEqualTo("c.txt");

		Map<String, Object> committed = committedOnDone.get();
		Long revisedTurnId = ((Number) committed.get("current_turn_id")).longValue();
		assertThat(revisedTurnId).isNotEqualTo(originalSecondTurnId);
		assertThat(((Number) committed.get("previous_turn_id")).longValue()).isEqualTo(firstTurnId);
		assertThat(((Number) committed.get("revised_from_turn_id")).longValue()).isEqualTo(originalSecondTurnId);
		assertThat(committed.get("question_content")).isEqualTo("수정된 2번 질문");
		assertThat(committed.get("answer_content")).isEqualTo("수정 답변\n");
		assertThat(committed.get("request_type")).isEqualTo("REGENERATE");
		assertThat(committed.get("request_status")).isEqualTo("SUCCESS");
		assertThat(((Number) committed.get("token_count")).intValue()).isPositive();
		assertThat(committed.get("completed_at")).isNotNull();

		List<Map<String, Object>> originalAttachments = jdbc.queryForList(
				"SELECT file_content, deleted_at FROM beyond.attachment WHERE chat_turn_id = ? ORDER BY display_order",
				originalSecondTurnId);
		assertThat(originalAttachments).hasSize(2);
		assertThat(originalAttachments.get(0).get("file_content")).isEqualTo("첫째 a");
		assertThat(originalAttachments.get(0).get("deleted_at")).isNotNull();
		assertThat(originalAttachments.get(1).get("file_content")).isEqualTo("둘째 a");
		assertThat(originalAttachments.get(1).get("deleted_at")).isNull();

		JsonNode restoredAfter = session();
		assertThat(restoredAfter.get("messages").size()).isEqualTo(4);
		assertThat(restoredAfter.at("/messages/2/content").asString()).isEqualTo("수정된 2번 질문");
		assertThat(restoredAfter.at("/messages/2/attachments/0").asString()).isEqualTo("a.txt");
		assertThat(restoredAfter.at("/messages/2/attachments/1").asString()).isEqualTo("c.txt");
		assertThat(restoredAfter.at("/messages/3/content").asString()).isEqualTo("수정 답변\n");
		assertThat(restoredAfter.toString()).doesNotContain("첫째 a", "둘째 a", "새 c 본문");

		// done 이벤트가 돌려준 새 turnId로 연속 재수정도 성공해야 한다.
		String secondNewAttachmentToken = donePayload.get().at("/attachmentItems/1/id").asString();
		var secondRevise = send(revise(csrf, Map.of("targetTurnId", revisedTurnToken, "message", "연속 재수정 질문",
				"attachments", List.of(), "removedAttachmentIds", List.of(secondNewAttachmentToken))));
		assertThat(secondRevise.statusCode()).isEqualTo(200);
		assertThat(secondRevise.body()).contains("event:done");
		Long secondRevisedFrom = jdbc.queryForObject("""
				SELECT t.revised_from_turn_id
				FROM beyond.conversation c
				JOIN beyond.chat_turn t ON t.chat_turn_id = c.current_turn_id
				WHERE c.conversation_id = ?
				""", Long.class, conversationId);
		assertThat(secondRevisedFrom).isEqualTo(revisedTurnId);
	}

	@Test
	void rejectsRevisingPreviousTurnWithConflictAfterFollowUpIsAdded() throws Exception {
		TestMember member = createMember("오세훈", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		assertThat(send(chat(csrf, Map.of("message", "첫 질문"))).body()).contains("event:done");
		String firstTurnToken = session().at("/messages/0/turnId").asString();

		assertThat(send(chat(csrf, Map.of("message", "둘째 질문"))).body()).contains("event:done");
		Long conversationId = jdbc.queryForObject("SELECT conversation_id FROM beyond.conversation WHERE member_id = ?",
				Long.class, member.memberId());
		Long headBefore = jdbc.queryForObject(
				"SELECT current_turn_id FROM beyond.conversation WHERE conversation_id = ?", Long.class,
				conversationId);
		int turnsBefore = turnCount(conversationId);

		calls.clear();
		var stale = send(revise(csrf, Map.of("targetTurnId", firstTurnToken, "message", "이전 질문 수정 시도", "attachments",
				List.of(), "removedAttachmentIds", List.of())));
		assertThat(stale.statusCode()).isEqualTo(409);
		assertThat(calls).isEmpty();
		assertThat(jdbc.queryForObject("SELECT current_turn_id FROM beyond.conversation WHERE conversation_id = ?",
				Long.class, conversationId))
			.isEqualTo(headBefore);
		assertThat(turnCount(conversationId)).isEqualTo(turnsBefore);
	}

	@Test
	void preservesOriginalTurnAndAttachmentsWhenRevisionInferenceFails() throws Exception {
		TestMember member = createMember("윤서연", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		var files = List.of(Map.of("name", "keep.txt", "content", "보존될 첨부"));
		assertThat(send(chat(csrf, Map.of("message", "원본 질문", "attachments", files))).body()).contains("event:done");
		JsonNode before = session();
		String turnToken = before.at("/messages/0/turnId").asString();
		String attachmentToken = before.at("/messages/0/attachmentItems/0/id").asString();

		Long conversationId = jdbc.queryForObject("SELECT conversation_id FROM beyond.conversation WHERE member_id = ?",
				Long.class, member.memberId());
		Long originalHead = jdbc.queryForObject(
				"SELECT current_turn_id FROM beyond.conversation WHERE conversation_id = ?", Long.class,
				conversationId);

		answer = "data: {\"error\":{\"message\":\"revision-secret-error\"}}\n\n";
		var failed = send(revise(csrf, Map.of("targetTurnId", turnToken, "message", "실패할 수정", "attachments", List.of(),
				"removedAttachmentIds", List.of(attachmentToken))));
		assertThat(failed.statusCode()).isEqualTo(200);
		assertThat(failed.body()).contains("event:error").doesNotContain("revision-secret-error", "event:done");

		Map<String, Object> failedReq = jdbc.queryForMap("""
				SELECT request_type, request_status, completed_at, chat_turn_id
				FROM beyond.inference_request
				WHERE conversation_id = ?
				ORDER BY inference_request_id DESC
				LIMIT 1
				""", conversationId);
		assertThat(failedReq.get("request_type")).isEqualTo("REGENERATE");
		assertThat(failedReq.get("request_status")).isEqualTo("FAILED");
		assertThat(failedReq.get("completed_at")).isNotNull();
		assertThat(failedReq.get("chat_turn_id")).isNull();
		assertThat(jdbc.queryForObject("SELECT current_turn_id FROM beyond.conversation WHERE conversation_id = ?",
				Long.class, conversationId))
			.isEqualTo(originalHead);
		assertThat(turnCount(conversationId)).isOne();
		assertThat(jdbc.queryForObject("SELECT deleted_at FROM beyond.attachment WHERE chat_turn_id = ?", Instant.class,
				originalHead))
			.isNull();

		JsonNode after = session();
		assertThat(after.at("/messages/0/content").asString()).isEqualTo("원본 질문");
		assertThat(after.at("/messages/0/attachments/0").asString()).isEqualTo("keep.txt");
		assertThat(after.at("/messages/1/content").asString()).isEqualTo("안녕 하세요\n");
	}

	@Test
	void enforcesRevisionBoundaryErrorsForBadInputAuthAndConcurrency() throws Exception {
		// 1) 미인증 수정 요청은 401로 차단한다.
		String anonCsrf = session().get("csrfToken").asString();
		assertThat(send(revise(anonCsrf, Map.of("targetTurnId", "any", "message", "수정", "attachments", List.of(),
				"removedAttachmentIds", List.of())))
			.statusCode()).isEqualTo(401);

		TestMember member = createMember("강도현", MemberStatus.ACTIVE);
		String csrf = loginAs(member);

		assertThat(send(chat(csrf,
				Map.of("message", "첫 질문", "attachments", List.of(Map.of("name", "first.txt", "content", "1")))))
			.body()).contains("event:done");
		assertThat(send(
				chat(csrf, Map.of("message", "", "attachments", List.of(Map.of("name", "last.txt", "content", "2")))))
			.body()).contains("event:done");

		JsonNode restored = session();
		String firstAttachmentToken = restored.at("/messages/0/attachmentItems/0/id").asString();
		String lastTurnToken = restored.at("/messages/2/turnId").asString();
		String lastAttachmentToken = restored.at("/messages/2/attachmentItems/0/id").asString();

		// 2) 위변조 ID, 이전 턴 첨부 ID, 마지막 첨부 제거 후 빈 질문은 400으로 거절한다.
		assertThat(send(revise(csrf, Map.of("targetTurnId", "tampered-token", "message", "수정", "attachments", List.of(),
				"removedAttachmentIds", List.of())))
			.statusCode()).isEqualTo(400);
		assertThat(send(revise(csrf, Map.of("targetTurnId", lastTurnToken, "message", "수정", "attachments", List.of(),
				"removedAttachmentIds", List.of(firstAttachmentToken))))
			.statusCode()).isEqualTo(400);
		assertThat(send(revise(csrf, Map.of("targetTurnId", lastTurnToken, "message", "   ", "attachments", List.of(),
				"removedAttachmentIds", List.of(lastAttachmentToken))))
			.statusCode()).isEqualTo(400);

		// 3) 동시 진행 중 수정 요청은 409로 거절한다.
		received = new CountDownLatch(1);
		resume = new CountDownLatch(1);
		var inFlight = browser.sendAsync(chat(csrf, Map.of("message", "진행 중 질문")), BodyHandlers.ofString());
		try {
			assertThat(received.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(send(revise(csrf, Map.of("targetTurnId", lastTurnToken, "message", "동시 수정", "attachments",
					List.of(), "removedAttachmentIds", List.of())))
				.statusCode()).isEqualTo(409);
		}
		finally {
			resume.countDown();
		}
		assertThat(inFlight.join().body()).contains("event:done");

		// 4) 비활성 회원의 수정 요청은 401로 차단한다.
		String currentTurnToken = session().at("/messages/4/turnId").asString();
		jdbc.update("UPDATE beyond.member SET member_status = ? WHERE member_id = ?", MemberStatus.INACTIVE.name(),
				member.memberId());
		assertThat(send(revise(csrf, Map.of("targetTurnId", currentTurnToken, "message", "비활성 수정", "attachments",
				List.of(), "removedAttachmentIds", List.of())))
			.statusCode()).isEqualTo(401);
	}

	private TestMember createMember(String name, MemberStatus status) {
		String loginId = "test-" + UUID.randomUUID();
		String rawPassword = "pw-" + UUID.randomUUID();
		String hash = passwordEncoder.encode(rawPassword);
		Long memberId = transactions.execute(tx -> {
			Member saved = members.save(new Member(loginId, hash, name, Instant.now()));
			return saved.getMemberId();
		});
		if (status != MemberStatus.ACTIVE) {
			jdbc.update("UPDATE beyond.member SET member_status = ? WHERE member_id = ?", status.name(), memberId);
		}
		return new TestMember(memberId, loginId, rawPassword);
	}

	private String loginAs(TestMember member) throws IOException, InterruptedException {
		String csrf = session().get("csrfToken").asString();
		var response = send(login(csrf, member.loginId(), member.password()));
		assertThat(response.statusCode()).isEqualTo(200);
		return json.readTree(response.body()).get("csrfToken").asString();
	}

	private HttpRequest.Builder request(String path) {
		return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
	}

	private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
		var response = browser.send(request, BodyHandlers.ofString());
		chatVersion = ChatTestVersion.read(json, response, chatVersion);
		return response;
	}

	private JsonNode session() throws IOException, InterruptedException {
		var response = send(request("/api/session").build());
		assertThat(response.statusCode()).isEqualTo(200);
		return json.readTree(response.body());
	}

	private HttpRequest login(String csrf, String loginId, String password) {
		return request("/api/auth/login").header("Content-Type", "application/json")
			.header("X-CSRF-TOKEN", csrf)
			.POST(HttpRequest.BodyPublishers
				.ofString(json.writeValueAsString(Map.of("loginId", loginId, "password", password))))
			.build();
	}

	private HttpRequest logout(String csrf) {
		return request("/api/auth/logout").header("X-CSRF-TOKEN", csrf)
			.POST(HttpRequest.BodyPublishers.noBody())
			.build();
	}

	private HttpRequest newSession(String csrf) {
		return request("/api/session/new").header("X-CSRF-TOKEN", csrf)
			.POST(HttpRequest.BodyPublishers.noBody())
			.build();
	}

	private HttpRequest chat(String csrf, Map<String, ?> question) {
		return request("/api/chat").header("Content-Type", "application/json")
			.header("X-Chat-Version", chatVersion)
			.header("X-CSRF-TOKEN", csrf)
			.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(question)))
			.build();
	}

	private HttpRequest revise(String csrf, Map<String, ?> revision) {
		return request("/api/chat/revise").header("Content-Type", "application/json")
			.header("X-CSRF-TOKEN", csrf)
			.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(revision)))
			.build();
	}

	private String sessionCookieValue() {
		return cookies.getCookieStore()
			.getCookies()
			.stream()
			.filter(cookie -> "JSESSIONID".equals(cookie.getName()))
			.map(HttpCookie::getValue)
			.findFirst()
			.orElse("");
	}

	private int turnCount(Long conversationId) {
		return jdbc.queryForObject("SELECT count(*) FROM beyond.chat_turn WHERE conversation_id = ?", Integer.class,
				conversationId);
	}

	private Long awaitSingleConversationId(Long memberId) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (System.nanoTime() < deadline) {
			List<Long> ids = jdbc.queryForList("SELECT conversation_id FROM beyond.conversation WHERE member_id = ?",
					Long.class, memberId);
			if (!ids.isEmpty()) {
				return ids.getFirst();
			}
			Thread.sleep(50);
		}
		throw new AssertionError("대화가 생성되지 않았습니다.");
	}

	private Map<String, Object> awaitFinishedRequest(Long conversationId) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (System.nanoTime() < deadline) {
			List<Map<String, Object>> rows = jdbc.queryForList(
					"SELECT request_status, completed_at, chat_turn_id FROM beyond.inference_request WHERE conversation_id = ?",
					conversationId);
			if (!rows.isEmpty() && !"PROCESSING".equals(rows.getFirst().get("request_status"))) {
				return rows.getFirst();
			}
			Thread.sleep(50);
		}
		throw new AssertionError("추론 요청이 종료 상태로 전이되지 않았습니다.");
	}

	private record TestMember(Long memberId, String loginId, String password) {
	}

	@FunctionalInterface
	private interface ExchangeHandler {

		void handle(HttpExchange exchange) throws IOException;

	}

}
