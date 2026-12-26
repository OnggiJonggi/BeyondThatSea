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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ChatIntegrationTests {

	private static final String COMPLETIONS = "/v1/chat/completions";

	private static final String QUESTION = "  앞뒤 공백과 줄바꿈 \r\n \"원문\" 🌊\t ";

	private static HttpServer upstream;

	private final int port;

	private final ObjectMapper json;

	private final HttpClient browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();

	private final ConcurrentLinkedQueue<JsonNode> calls = new ConcurrentLinkedQueue<>();

	private final ConcurrentLinkedQueue<URI> polls = new ConcurrentLinkedQueue<>();

	private final CountDownLatch received = new CountDownLatch(1);

	private String chatVersion = "anonymous";

	private volatile String redirect;

	private volatile CountDownLatch resume = new CountDownLatch(0);

	private volatile String answer = """
			data: {"choices":[{"delta":{"role":"assistant","reasoning":"private"}}]}

			data: {"choices":[{"delta":{"reasoning_content":"private"}}]}

			data: {"choices":[{"delta":{"content":"안녕"}}]}

			data: {"choices":[{"delta":{"content":" 하세요\\n"}}]}

			data: [DONE]

			""";

	@Autowired
	ChatIntegrationTests(@LocalServerPort int port, ObjectMapper json) {
		this.port = port;
		this.json = json;
	}

	@BeforeAll
	static void startUpstream() throws IOException {
		upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		upstream.start();
	}

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		registry.add("modal.base-url", () -> "http://127.0.0.1:" + upstream.getAddress().getPort());
		registry.add("modal.key", () -> "test-key");
		registry.add("modal.secret", () -> "test-secret");
	}

	@BeforeEach
	void mockInference() {
		upstream.createContext(COMPLETIONS, exchange -> {
			try (exchange) {
				if (exchange.getRequestMethod().equals("GET")) {
					polls.add(exchange.getRequestURI());
				}
				else {
					calls.add(json.readTree(exchange.getRequestBody()));
					received.countDown();
					try {
						resume.await(5, TimeUnit.SECONDS);
					}
					catch (InterruptedException ex) {
						Thread.currentThread().interrupt();
						return;
					}
				}
				var headers = exchange.getRequestHeaders();
				if (!"test-key".equals(headers.getFirst("Modal-Key"))
						|| !"test-secret".equals(headers.getFirst("Modal-Secret"))) {
					exchange.sendResponseHeaders(401, -1);
					return;
				}
				if (redirect != null && exchange.getRequestMethod().equals("POST")) {
					exchange.getResponseHeaders().set("Location", redirect);
					exchange.sendResponseHeaders(303, -1);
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
	void sendsOnlyOriginalQuestionAndStreamsOnlyVisibleTokens() throws Exception {
		var initial = session();
		assertThat(initial.get("messages").size()).isZero();

		var response = send(chat(initial.get("csrfToken").asString()));

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
		assertThat(response.body()).contains("event:token\ndata: {\"text\":\"안녕\"}\n\n")
			.contains("event:token\ndata: {\"text\":\" 하세요\\n\"}\n\n")
			.contains("event:done\ndata: {\"chatVersion\":")
			.doesNotContain("private", "test-secret");
		assertThat(calls).hasSize(1);
		var body = calls.element();
		assertThat(body.get("model").asString()).isEqualTo("openai/gpt-oss-20b");
		assertThat(body.get("stream").asBoolean()).isTrue();
		assertThat(body.get("messages").size()).isEqualTo(1);
		assertThat(body.at("/messages/0/role").asString()).isEqualTo("user");
		assertThat(body.at("/messages/0/content").asString()).isEqualTo(QUESTION);
	}

	@Test
	void rejectsStaleTabWithoutSendingAnotherQuestionToModel() throws Exception {
		String csrf = session().get("csrfToken").asString();
		var stale = chat(csrf);
		assertThat(send(chat(csrf)).body()).contains("event:done");
		assertThat(send(stale).statusCode()).isEqualTo(409);
		assertThat(calls).hasSize(1);
	}

	@Test
	void sendsCompletedTurnsUntilNewSessionAndRotatesToken() throws Exception {
		String token = session().get("csrfToken").asString();
		assertThat(send(chat(token)).statusCode()).isEqualTo(200);

		assertThat(session().get("messages").size()).isEqualTo(2);
		assertThat(send(chat(token)).statusCode()).isEqualTo(200);
		calls.remove();
		var messages = calls.remove().get("messages");
		assertThat(messages.size()).isEqualTo(3);
		assertThat(messages.at("/0/content").asString()).isEqualTo(QUESTION);
		assertThat(messages.at("/1/role").asString()).isEqualTo("assistant");
		assertThat(messages.at("/1/content").asString()).isEqualTo("안녕 하세요\n");
		assertThat(messages.at("/2/content").asString()).isEqualTo(QUESTION);

		var reset = request("/api/session/new").header("X-CSRF-TOKEN", token)
			.POST(HttpRequest.BodyPublishers.noBody())
			.build();
		var fresh = json.readTree(send(reset).body());
		assertThat(fresh.get("messages").size()).isZero();
		assertThat(send(chat(token)).statusCode()).isEqualTo(403);
		String replacement = fresh.get("csrfToken").asString();
		assertThat(send(chat(replacement)).statusCode()).isEqualTo(200);
		assertThat(calls.remove().get("messages").size()).isEqualTo(1);
	}

	@Test
	void keepsAttachmentTextInContextAndOnlyNamesInTranscript() throws Exception {
		String token = session().get("csrfToken").asString();
		var files = List.of(Map.of("name", "표.CSV", "content", "a,b\n1,2"),
				Map.of("name", "note.txt", "content", "메모"));
		assertThat(send(chat(token, Map.of("message", "", "attachments", files))).body()).contains("event:done");
		var transcript = session().get("messages");
		assertThat(transcript.at("/0/attachments/0").asString()).isEqualTo("표.CSV");
		assertThat(transcript.at("/0/attachments/1").asString()).isEqualTo("note.txt");
		assertThat(transcript.toString()).doesNotContain("메모");
		assertThat(send(chat(token)).body()).contains("event:done");
		assertThat(calls).allSatisfy(call -> assertThat(call.at("/messages/0/content").asString()).contains("표.CSV",
				"a,b\n1,2", "note.txt", "메모"));
	}

	@Test
	void rejectsUnsupportedAttachmentBeforeStartingTurn() throws Exception {
		String token = session().get("csrfToken").asString();
		var files = List.of(Map.of("name", "test.pdf", "content", "data"));
		assertThat(send(chat(token, Map.of("message", QUESTION, "attachments", files))).statusCode()).isEqualTo(400);
		assertThat(calls).isEmpty();
	}

	@Test
	void compressesOldestSixKPrivatelyAndKeepsTranscriptAfterFailedSummary() throws Exception {
		String token = session().get("csrfToken").asString();
		String longMessage = " x".repeat(6144) + " y".repeat(2048);
		assertThat(send(chat(token, Map.of("message", longMessage))).body()).contains("event:done");
		calls.clear();
		String success = answer;
		answer = "data: [DONE]\n\n";
		assertThat(send(chat(token)).body()).contains("event:error");
		assertThat(calls).hasSize(1);
		var failed = calls.remove();
		assertThat(failed.at("/messages/0/content").asString()).contains(" x".repeat(6144)).doesNotContain(" y");
		assertThat(session().get("messages").size()).isEqualTo(2);

		answer = success;
		var result = send(chat(token));
		assertThat(result.body()).containsOnlyOnce("안녕").contains("event:done");
		assertThat(calls).hasSize(2);
		assertThat(calls.remove()).isEqualTo(failed);
		var context = calls.remove().get("messages");
		assertThat(context.at("/0/content").asString()).contains("이전 대화 요약", "안녕");
		assertThat(context.at("/1/content").asString()).isEqualTo(" y".repeat(2048));
		assertThat(context.at("/2/role").asString()).isEqualTo("assistant");
		assertThat(context.at("/3/content").asString()).isEqualTo(QUESTION);
		assertThat(session().at("/messages/0/content").asString()).isEqualTo(longMessage);
		assertThat(send(chat(token)).body()).contains("event:done");
		assertThat(calls).hasSize(1);
		assertThat(calls.element().at("/messages/0/content").asString()).contains("이전 대화 요약");
	}

	@Test
	void rejectsConcurrentDuplicateBeforeInference() throws Exception {
		resume = new CountDownLatch(1);
		var request = chat(session().get("csrfToken").asString());
		var first = browser.sendAsync(request, BodyHandlers.ofString());
		try {
			assertThat(received.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(send(request).statusCode()).isEqualTo(409);
		}
		finally {
			resume.countDown();
		}
		assertThat(first.join().statusCode()).isEqualTo(200);
		assertThat(calls).hasSize(1);
	}

	@Test
	void protectsBothPostsWithCsrf() throws Exception {
		session();
		assertThat(send(chat("wrong")).statusCode()).isEqualTo(403);
		var reset = request("/api/session/new").POST(HttpRequest.BodyPublishers.noBody()).build();
		assertThat(send(reset).statusCode()).isEqualTo(403);
		assertThat(calls).isEmpty();
	}

	@Test
	void followsResultUrlWithoutResendingQuestion() throws Exception {
		redirect = COMPLETIONS + "?request=1";
		var response = send(chat(session().get("csrfToken").asString()));
		assertThat(response.body()).contains("event:token", "event:done");
		assertThat(calls).hasSize(1);
		assertThat(polls).containsExactly(URI.create(redirect));
	}

	@Test
	void doesNotForwardCredentialsToAnotherEndpoint() throws Exception {
		redirect = COMPLETIONS + "/other?request=1";
		var response = send(chat(session().get("csrfToken").asString()));
		assertThat(response.body()).contains("event:error");
		assertThat(calls).hasSize(1);
		assertThat(polls).isEmpty();
	}

	@Test
	void upstreamErrorIsRedactedAndAllowsManualRetryWithoutPartialHistory() throws Exception {
		String success = answer;
		answer = "data: {\"error\":{\"message\":\"private\"}}\n\n";
		var request = chat(session().get("csrfToken").asString());
		var response = send(request);
		assertThat(response.body()).contains("event:error").doesNotContain("private", "event:done");
		assertThat(calls).hasSize(1);
		assertThat(session().get("messages").size()).isZero();
		answer = success;
		assertThat(send(request).body()).contains("event:done");
		assertThat(calls).hasSize(2);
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

	private HttpRequest chat(String token) {
		return chat(token, Map.of("message", QUESTION));
	}

	private HttpRequest chat(String token, Map<String, ?> question) {
		return request("/api/chat").header("Content-Type", "application/json")
			.header("X-Chat-Version", chatVersion)
			.header("X-CSRF-TOKEN", token)
			.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(question)))
			.build();
	}

}
