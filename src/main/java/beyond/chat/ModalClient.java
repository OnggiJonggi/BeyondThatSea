package beyond.chat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@Slf4j
class ModalClient {

	private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(5);
	private static final int MAX_RESULT_REDIRECTS = 2;

	private final ObjectMapper json;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();
	private final String baseUrl;
	private final String key;
	private final String secret;

	ModalClient(ObjectMapper json, @Value("${modal.base-url}") String baseUrl,
			@Value("${modal.key}") String key, @Value("${modal.secret}") String secret) {
		this.json = json;
		this.baseUrl = baseUrl;
		this.key = key;
		this.secret = secret;
	}

	@FunctionalInterface
	interface TokenSink {
		void send(String text) throws IOException;
	}

	void stream(String message, TokenSink sink) throws IOException, InterruptedException {
		if (baseUrl.isBlank() || key.isBlank() || secret.isBlank()) {
			throw new IllegalStateException("Modal 연결 설정 누락");
		}
		var body = Map.of(
				"model", "openai/gpt-oss-20b",
				"messages", List.of(Map.of("role", "user", "content", message)),
				"reasoning_effort", "low",
				"max_tokens", 2048,
				"stream", true);
		var response = send(json.writeValueAsBytes(body));
		try (var lines = response.body()) {
			if (response.statusCode() != 200) {
				log.warn("Modal HTTP {}", response.statusCode());
				throw new IOException("Modal HTTP " + response.statusCode());
			}
			var iterator = lines.iterator();
			boolean answered = false;
			while (iterator.hasNext()) {
				String line = iterator.next();
				if (!line.startsWith("data:")) {
					continue;
				}
				String data = line.substring(5).strip();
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
	}

	private HttpResponse<Stream<String>> send(byte[] body) throws IOException, InterruptedException {
		URI endpoint = URI.create(baseUrl).resolve("/v1/chat/completions");
		long deadline = System.nanoTime() + REQUEST_TIMEOUT.toNanos();
		var request = authorizedRequest(endpoint).timeout(REQUEST_TIMEOUT)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
		var response = http.send(request, HttpResponse.BodyHandlers.ofLines());

		// Modal은 기동이 150초를 넘기면 기존 실행 결과를 가리키는 303을 보낼 수 있다.
		// 원래 주소에 조회용 쿼리가 추가된 경우에만 인증 헤더를 다시 보낸다.
		for (int i = 0; i < MAX_RESULT_REDIRECTS && response.statusCode() == 303; i++) {
			response.body().close();
			String location = response.headers().firstValue("Location").orElse("");
			URI result = location.startsWith("?") ? URI.create(endpoint + location) : endpoint.resolve(location);
			Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
			if (!endpoint.getScheme().equals(result.getScheme())
					|| !endpoint.getRawAuthority().equals(result.getRawAuthority())
					|| !endpoint.getRawPath().equals(result.getRawPath())
					|| result.getRawQuery() == null || !remaining.isPositive()) {
				throw new IOException("Modal 결과 조회 불가");
			}
			var poll = authorizedRequest(result).timeout(remaining).GET().build();
			response = http.send(poll, HttpResponse.BodyHandlers.ofLines());
		}
		return response;
	}

	private HttpRequest.Builder authorizedRequest(URI uri) {
		return HttpRequest.newBuilder(uri)
				.header("Modal-Key", key)
				.header("Modal-Secret", secret)
				.header("Accept", "text/event-stream");
	}
}
