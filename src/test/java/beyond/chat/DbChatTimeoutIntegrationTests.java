package beyond.chat;

import java.io.IOException;
import java.net.CookieManager;
import java.net.InetSocketAddress;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import beyond.persistence.Member;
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
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
		properties = { "modal.request-timeout=500ms", "chat.stream-timeout=1100ms" })
@ActiveProfiles("db")
@EnabledIfEnvironmentVariable(named = "BTS_TEST_ISOLATED_DB", matches = "true")
class DbChatTimeoutIntegrationTests {

	private static final String COMPLETIONS = "/v1/chat/completions";

	private static final String SUCCESS_ANSWER = """
			data: {"choices":[{"delta":{"content":"정상 응답"}}]}

			data: [DONE]

			""";

	private static HttpServer upstream;

	private final int port;

	private final ObjectMapper json;

	private final JdbcTemplate jdbc;

	private final TransactionTemplate transactions;

	private final MemberRepository members;

	private final PasswordEncoder passwordEncoder;

	private String chatVersion = "anonymous";

	private HttpClient browser;

	private volatile ExchangeHandler handler;

	@Autowired
	DbChatTimeoutIntegrationTests(@LocalServerPort int port, ObjectMapper json, JdbcTemplate jdbc,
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
	void setup() {
		browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
		handler = this::respondNormally;
		upstream.createContext(COMPLETIONS, exchange -> {
			try (exchange) {
				handler.handle(exchange);
			}
		});
	}

	@AfterEach
	void teardown() {
		upstream.removeContext(COMPLETIONS);
		browser.close();
	}

	@AfterAll
	static void stopUpstream() {
		upstream.stop(0);
	}

	@Test
	void recordsTimeoutOnSseStreamTimeoutAndReleasesSession() throws Exception {
		TestMember member = createMember();
		String csrf = loginAs(member);

		var releaseUpstream = new CountDownLatch(1);
		handler = exchange -> {
			exchange.getRequestBody().readAllBytes();
			// 응답 헤더를 즉시 보내 Modal 요청 시간 초과를 피하고, 본문 스트림 중 지연으로 SSE onTimeout을 유발한다.
			exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
			exchange.sendResponseHeaders(200, 0);
			var out = exchange.getResponseBody();
			out.write("data: {\"choices\":[{\"delta\":{\"content\":\"지연\"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
			out.flush();
			try {
				releaseUpstream.await(10, TimeUnit.SECONDS);
			}
			catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		};

		try {
			var timedOut = send(chat(csrf, Map.of("message", "SSE 시간 초과 테스트")));
			assertThat(timedOut.statusCode()).isEqualTo(200);
			assertThat(timedOut.body()).doesNotContain("event:done");

			Long conversationId = awaitConversationId(member.memberId());
			Map<String, Object> request = awaitFinishedRequest(conversationId);
			assertThat(request.get("request_status")).isEqualTo("TIMEOUT");
			assertThat(request.get("completed_at")).isNotNull();
			assertThat(request.get("chat_turn_id")).isNull();
			assertThat(turnCount(conversationId)).isZero();

			handler = this::respondNormally;
			var retry = send(chat(csrf, Map.of("message", "재시도")));
			assertThat(retry.statusCode()).isEqualTo(200);
			assertThat(retry.body()).contains("event:done");
			assertThat(turnCount(conversationId)).isOne();
		}
		finally {
			releaseUpstream.countDown();
		}
	}

	@Test
	void recordsTimeoutOnModalHttpTimeoutAndReleasesSession() throws Exception {
		TestMember member = createMember();
		String csrf = loginAs(member);

		var releaseUpstream = new CountDownLatch(1);
		handler = exchange -> {
			exchange.getRequestBody().readAllBytes();
			// 응답 헤더 자체를 지연시켜 ModalClient의 HttpTimeoutException을 유발한다.
			try {
				releaseUpstream.await(10, TimeUnit.SECONDS);
			}
			catch (InterruptedException ignored) {
				Thread.currentThread().interrupt();
			}
		};

		try {
			var timedOut = send(chat(csrf, Map.of("message", "업스트림 시간 초과 테스트")));
			assertThat(timedOut.statusCode()).isEqualTo(200);
			assertThat(timedOut.body()).contains("event:error").doesNotContain("event:done");

			Long conversationId = awaitConversationId(member.memberId());
			Map<String, Object> request = awaitFinishedRequest(conversationId);
			assertThat(request.get("request_status")).isEqualTo("TIMEOUT");
			assertThat(request.get("completed_at")).isNotNull();
			assertThat(request.get("chat_turn_id")).isNull();
			assertThat(turnCount(conversationId)).isZero();

			handler = this::respondNormally;
			var retry = send(chat(csrf, Map.of("message", "재시도")));
			assertThat(retry.statusCode()).isEqualTo(200);
			assertThat(retry.body()).contains("event:done");
			assertThat(turnCount(conversationId)).isOne();
		}
		finally {
			releaseUpstream.countDown();
		}
	}

	private void respondNormally(HttpExchange exchange) throws IOException {
		exchange.getRequestBody().readAllBytes();
		exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
		exchange.sendResponseHeaders(200, 0);
		exchange.getResponseBody().write(SUCCESS_ANSWER.getBytes(StandardCharsets.UTF_8));
	}

	private TestMember createMember() {
		String loginId = "timeout-" + UUID.randomUUID();
		String password = "pw-" + UUID.randomUUID();
		String hash = passwordEncoder.encode(password);
		Long memberId = transactions.execute(tx -> {
			Member saved = members.save(new Member(loginId, hash, "시간초과테스트", Instant.now()));
			return saved.getMemberId();
		});
		return new TestMember(memberId, loginId, password);
	}

	private String loginAs(TestMember member) throws IOException, InterruptedException {
		var sessionResponse = send(request("/api/session").build());
		assertThat(sessionResponse.statusCode()).isEqualTo(200);
		String csrf = json.readTree(sessionResponse.body()).get("csrfToken").asString();
		var loginResponse = send(request("/api/auth/login").header("Content-Type", "application/json")
			.header("X-CSRF-TOKEN", csrf)
			.POST(HttpRequest.BodyPublishers
				.ofString(json.writeValueAsString(Map.of("loginId", member.loginId(), "password", member.password()))))
			.build());
		assertThat(loginResponse.statusCode()).isEqualTo(200);
		return json.readTree(loginResponse.body()).get("csrfToken").asString();
	}

	private HttpRequest.Builder request(String path) {
		return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
	}

	private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
		var response = browser.send(request, BodyHandlers.ofString());
		chatVersion = ChatTestVersion.read(json, response, chatVersion);
		return response;
	}

	private HttpRequest chat(String csrf, Map<String, ?> question) {
		return request("/api/chat").header("Content-Type", "application/json")
			.header("X-Chat-Version", chatVersion)
			.header("X-CSRF-TOKEN", csrf)
			.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(question)))
			.build();
	}

	private int turnCount(Long conversationId) {
		return jdbc.queryForObject("SELECT count(*) FROM beyond.chat_turn WHERE conversation_id = ?", Integer.class,
				conversationId);
	}

	private Long awaitConversationId(Long memberId) throws InterruptedException {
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
