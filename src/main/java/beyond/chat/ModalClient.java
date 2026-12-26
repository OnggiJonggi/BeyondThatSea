package beyond.chat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@Slf4j
class ModalClient {

	private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(20);

	private static final int MAX_RESULT_REDIRECTS = 2;

	private static final int SUMMARY_MAX_TOKENS = 1024;

	private static final int ANSWER_MAX_TOKENS = 2048;

	private static final String DATA_PREFIX = "data:";

	private final ObjectMapper json;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();

	private final String baseUrl;

	private final String key;

	private final String secret;

	private final String model;

	private final Duration requestTimeout;

	ModalClient(ObjectMapper json, @Value("${modal.base-url}") String baseUrl, @Value("${modal.key}") String key,
			@Value("${modal.secret}") String secret, @Value("${modal.model:openai/gpt-oss-20b}") String model,
			@Value("${modal.request-timeout:5m}") Duration requestTimeout) {
		this.json = json;
		this.baseUrl = baseUrl;
		this.key = key;
		this.secret = secret;
		this.model = model;
		this.requestTimeout = requestTimeout;
	}

	String model() {
		return model;
	}

	String summarize(List<ChatMessage> history) throws IOException, InterruptedException {
		String prompt = """
				다음 JSON 대화 기록을 후속 대화에 쓸 수 있도록 500토큰 이내로 요약해 주세요.
				사용자 요구사항, 첨부 자료의 핵심 정보, 결정 사항, 수치, 미해결 질문을 보존해 주세요.
				""" + json.writeValueAsString(history);
		var summary = new StringBuilder();
		stream(List.of(new ChatMessage("user", prompt)), SUMMARY_MAX_TOKENS, summary::append);
		if (summary.toString().isBlank()) {
			throw new IOException("요약 누락");
		}
		return summary.toString();
	}

	void stream(List<ChatMessage> messages, TokenSink sink) throws IOException, InterruptedException {
		stream(messages, ANSWER_MAX_TOKENS, sink);
	}

	private void stream(List<ChatMessage> messages, int maxTokens, TokenSink sink)
			throws IOException, InterruptedException {
		if (baseUrl.isBlank() || key.isBlank() || secret.isBlank()) {
			throw new IllegalStateException("Modal 연결 설정 누락");
		}
		var body = Map.of("model", model, "messages", messages, "reasoning_effort", "low", "max_tokens", maxTokens,
				"stream", true);
		var response = sendCompletionRequest(json.writeValueAsBytes(body));
		try (var lines = response.body()) {
			if (response.statusCode() != HttpStatus.OK.value()) {
				log.warn("Modal HTTP {}", response.statusCode());
				throw new IOException("Modal HTTP " + response.statusCode());
			}
			readTokens(lines, sink);
		}
	}

	private void readTokens(Stream<String> lines, TokenSink sink) throws IOException {
		var iterator = lines.iterator();
		boolean answered = false;
		while (iterator.hasNext()) {
			String line = iterator.next();
			if (!line.startsWith(DATA_PREFIX)) {
				continue;
			}
			String data = line.substring(DATA_PREFIX.length()).strip();
			if ("[DONE]".equals(data)) {
				if (!answered) {
					throw new IOException("최종 답변 누락");
				}
				return;
			}
			JsonNode chunk = json.readTree(data);
			if (chunk.hasNonNull("error")) {
				throw new IOException("추론 오류");
			}
			// GPT-OSS의 reasoning 필드와 역할, 사용량 등 메타데이터는 브라우저에 보내지 않는다.
			String text = chunk.at("/choices/0/delta/content").asString("");
			if (!text.isEmpty()) {
				sink.send(text);
				answered = true;
			}
		}
		throw new IOException("응답 스트림이 완료 전에 종료됨");
	}

	private HttpResponse<Stream<String>> sendCompletionRequest(byte[] body) throws IOException, InterruptedException {
		URI endpoint = URI.create(baseUrl).resolve("/v1/chat/completions");
		long deadline = System.nanoTime() + requestTimeout.toNanos();
		var request = authorizedRequest(endpoint).timeout(requestTimeout)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofByteArray(body))
			.build();
		var response = http.send(request, HttpResponse.BodyHandlers.ofLines());

		// Modal은 기동이 150초를 넘기면 기존 실행 결과를 가리키는 303을 보낼 수 있다.
		for (int i = 0; i < MAX_RESULT_REDIRECTS && response.statusCode() == HttpStatus.SEE_OTHER.value(); i++) {
			response.body().close();
			String location = response.headers().firstValue("Location").orElse("");
			URI result = location.startsWith("?") ? URI.create(endpoint + location) : endpoint.resolve(location);
			if (!isResultUri(endpoint, result)) {
				throw new IOException("Modal 결과 조회 불가");
			}
			Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
			if (!remaining.isPositive()) {
				throw new HttpTimeoutException("Modal 요청 시간 초과");
			}
			var poll = authorizedRequest(result).timeout(remaining).GET().build();
			response = http.send(poll, HttpResponse.BodyHandlers.ofLines());
		}
		return response;
	}

	private boolean isResultUri(URI endpoint, URI result) {
		// 원래 주소에 조회용 쿼리가 추가된 경우에만 인증 헤더를 다시 보낸다.
		return endpoint.getScheme().equals(result.getScheme())
				&& endpoint.getRawAuthority().equals(result.getRawAuthority())
				&& endpoint.getRawPath().equals(result.getRawPath()) && result.getRawQuery() != null;
	}

	private HttpRequest.Builder authorizedRequest(URI uri) {
		return HttpRequest.newBuilder(uri)
			.header("Modal-Key", key)
			.header("Modal-Secret", secret)
			.header("Accept", "text/event-stream");
	}

	@FunctionalInterface
	interface TokenSink {

		void send(String text) throws IOException;

	}

}
