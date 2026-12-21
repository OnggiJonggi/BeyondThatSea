package beyond.chat;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import lombok.RequiredArgsConstructor;

@RestController
@RequiredArgsConstructor
class ChatController {

	private final ChatSession session;
	private final ModalClient modal;

	record Question(String message) {}

	@PostMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	ResponseEntity<SseEmitter> ask(@RequestBody Question question) {
		if (question.message() == null) {
			return ResponseEntity.badRequest().build();
		}
		if (!session.tryUse()) {
			return ResponseEntity.status(409).build();
		}

		var emitter = new SseEmitter(Duration.ofMinutes(6).toMillis());
		var worker = Thread.ofVirtual().unstarted(() -> answer(question.message(), emitter));
		emitter.onTimeout(worker::interrupt);
		emitter.onError(error -> worker.interrupt());
		worker.start();
		return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(emitter);
	}

	private void answer(String question, SseEmitter emitter) {
		try {
			emitter.send(SseEmitter.event().comment("connected"));
			modal.stream(question, text ->
					emitter.send(SseEmitter.event().name("token").data(Map.of("text", text))));
			emitter.send(SseEmitter.event().name("done").data(Map.of()));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (IOException | RuntimeException e) {
			// 외부 오류 본문에 질문이나 인증 정보가 포함될 수 있다.
			try {
				emitter.send(SseEmitter.event().name("error").data(Map.of("message",
						"AI 응답을 받지 못했습니다. 잠시 후 새 대화를 시작해 주세요.")));
			} catch (IOException | IllegalStateException disconnected) {
				// 클라이언트가 연결을 닫음
			}
		} finally {
			emitter.complete();
		}
	}
}
