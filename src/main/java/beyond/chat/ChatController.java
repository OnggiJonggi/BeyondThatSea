package beyond.chat;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.springframework.http.HttpStatus;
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

	private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(6);

	private final ChatSession session;

	private final ModalClient modal;

	@PostMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	ResponseEntity<SseEmitter> ask(@RequestBody Question question) {
		if (question.message() == null) {
			return ResponseEntity.badRequest().build();
		}
		if (!session.tryUse()) {
			return ResponseEntity.status(HttpStatus.CONFLICT).build();
		}

		var emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
		var worker = Thread.ofVirtual().unstarted(() -> answer(question.message(), emitter));
		emitter.onTimeout(worker::interrupt);
		emitter.onError(error -> worker.interrupt());
		worker.start();
		return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(emitter);
	}

	private void answer(String question, SseEmitter emitter) {
		try {
			emitter.send(SseEmitter.event().comment("connected"));
			modal.stream(question, text -> emitter.send(SseEmitter.event().name("token").data(Map.of("text", text))));
			emitter.send(SseEmitter.event().name("done").data(Map.of()));
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		catch (IOException | RuntimeException e) {
			sendError(emitter);
		}
		finally {
			emitter.complete();
		}
	}

	private void sendError(SseEmitter emitter) {
		// 외부 오류 본문에 질문이나 인증 정보가 포함될 수 있어 고정 문구만 전송한다.
		try {
			emitter
				.send(SseEmitter.event().name("error").data(Map.of("message", "AI 응답을 받지 못했습니다. 잠시 후 새 대화를 시작해 주세요.")));
		}
		catch (IOException | IllegalStateException disconnected) {
			// 연결이 이미 닫혔다면 오류 이벤트도 보낼 수 없다.
		}
	}

	record Question(String message) {
	}

}
