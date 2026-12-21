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

	private volatile String redirect;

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
		assertThat(initial.get("used").asBoolean()).isFalse();

		var response = send(chat(initial.get("csrfToken").asString()));

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
		assertThat(response.body()).contains("event:token\ndata: {\"text\":\"안녕\"}\n\n")
			.contains("event:token\ndata: {\"text\":\" 하세요\\n\"}\n\n")
			.endsWith("event:done\ndata: {}\n\n")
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
	void allowsAnotherQuestionOnlyWithANewSessionAndToken() throws Exception {
		String token = session().get("csrfToken").asString();
		assertThat(send(chat(token)).statusCode()).isEqualTo(200);

		assertThat(session().get("used").asBoolean()).isTrue();
		assertThat(send(chat(token)).statusCode()).isEqualTo(409);
		assertThat(calls).hasSize(1);

		var reset = request("/api/session/new").header("X-CSRF-TOKEN", token)
			.POST(HttpRequest.BodyPublishers.noBody())
			.build();
		var fresh = json.readTree(send(reset).body());
		assertThat(fresh.get("used").asBoolean()).isFalse();
		assertThat(send(chat(token)).statusCode()).isEqualTo(403);
		String replacement = fresh.get("csrfToken").asString();
		assertThat(send(chat(replacement)).statusCode()).isEqualTo(200);
		assertThat(calls).hasSize(2);
	}

	@Test
	void rejectsConcurrentDuplicateBeforeInference() throws Exception {
		var request = chat(session().get("csrfToken").asString());
		var first = browser.sendAsync(request, BodyHandlers.ofString());
		var second = browser.sendAsync(request, BodyHandlers.ofString());
		assertThat(List.of(first.join().statusCode(), second.join().statusCode())).containsExactlyInAnyOrder(200, 409);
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
	void upstreamErrorIsRedactedAndNeverRetried() throws Exception {
		answer = "data: {\"error\":{\"message\":\"private\"}}\n\n";
		var request = chat(session().get("csrfToken").asString());
		var response = send(request);
		assertThat(response.body()).contains("event:error").doesNotContain("private", "event:done");
		assertThat(send(request).statusCode()).isEqualTo(409);
		assertThat(calls).hasSize(1);
	}

	private HttpRequest.Builder request(String path) {
		return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(Duration.ofSeconds(10));
	}

	private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
		return browser.send(request, BodyHandlers.ofString());
	}

	private JsonNode session() throws IOException, InterruptedException {
		var response = send(request("/api/session").build());
		assertThat(response.statusCode()).isEqualTo(200);
		return json.readTree(response.body());
	}

	private HttpRequest chat(String token) {
		return request("/api/chat").header("Content-Type", "application/json")
			.header("X-CSRF-TOKEN", token)
			.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("message", QUESTION))))
			.build();
	}

}
