package beyond.chat;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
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

	private final ObjectProvider<ChatSession> sessions;

	private final ChatHistory history;

	private final ModalClient modal;

	@PostMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	ResponseEntity<SseEmitter> ask(@RequestBody ChatQuestion question) {
		if (!question.valid()) {
			return ResponseEntity.badRequest().build();
		}
		// 가상 스레드에는 요청 컨텍스트가 없으므로 여기에서 실제 세션 객체를 가져온다.
		var session = sessions.getObject();
		if (!session.tryBegin()) {
			return ResponseEntity.status(HttpStatus.CONFLICT).build();
		}

		var emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
		var worker = Thread.ofVirtual().unstarted(() -> answer(session, question, emitter));
		emitter.onTimeout(worker::interrupt);
		emitter.onError(error -> worker.interrupt());
		worker.start();
		return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(emitter);
	}

	private void answer(ChatSession session, ChatQuestion question, SseEmitter emitter) {
		try {
			streamTurn(session, question, emitter);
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

	private void streamTurn(ChatSession session, ChatQuestion question, SseEmitter emitter)
			throws IOException, InterruptedException {
		try {
			emitter.send(SseEmitter.event().comment("connected"));
			var context = history.prepare(session.history(), question.forModel());
			var answer = new StringBuilder();
			modal.stream(context, text -> {
				emitter.send(SseEmitter.event().name("token").data(Map.of("text", text)));
				answer.append(text);
			});
			session.save(question, context, answer.toString());
		}
		finally {
			session.finish();
		}
	}

	private void sendError(SseEmitter emitter) {
		// 외부 오류 본문에 질문이나 인증 정보가 포함될 수 있어 고정 문구만 전송한다.
		try {
			emitter.send(SseEmitter.event().name("error").data(Map.of("message", "AI 응답을 받지 못했습니다. 잠시 후 다시 시도해 주세요.")));
		}
		catch (IOException | IllegalStateException disconnected) {
			// 연결이 이미 닫혔다면 오류 이벤트도 보낼 수 없다.
		}
	}

}
