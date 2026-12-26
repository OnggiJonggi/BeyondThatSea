package beyond.chat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import beyond.persistence.InferenceRequest.RequestStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class ChatController {

	private final ChatBackend backend;

	private final ChatHistory history;

	private final ModalClient modal;

	private final Duration streamTimeout;

	ChatController(ChatBackend backend, ChatHistory history, ModalClient modal,
			@Value("${chat.stream-timeout:6m}") Duration streamTimeout) {
		this.backend = backend;
		this.history = history;
		this.modal = modal;
		this.streamTimeout = streamTimeout;
	}

	@PostMapping(value = "/api/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	ResponseEntity<SseEmitter> ask(@RequestBody ChatQuestion question, HttpServletRequest request,
			HttpServletResponse response) {
		if (question == null || !question.valid()) {
			return ResponseEntity.badRequest().build();
		}
		// 가상 스레드에는 요청 컨텍스트가 없으므로 여기에서 인증·세션 상태와 추론 시작을 확정한다.
		return stream(backend.begin(request, response, question));
	}

	@PostMapping(value = "/api/chat/revise", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	ResponseEntity<SseEmitter> revise(@RequestBody ChatRevision revision, HttpServletRequest request,
			HttpServletResponse response) {
		if (revision == null || !revision.valid()) {
			return ResponseEntity.badRequest().build();
		}
		return stream(backend.beginRevision(request, response, revision));
	}

	private ResponseEntity<SseEmitter> stream(ChatBackend.BeginResult result) {
		if (!result.ok()) {
			return ResponseEntity.status(result.errorStatus()).build();
		}
		var turn = result.turn();
		var abortReason = new AtomicReference<RequestStatus>();
		var emitter = new SseEmitter(streamTimeout.toMillis());
		var worker = Thread.ofVirtual().unstarted(() -> answer(turn, emitter, abortReason));
		emitter.onTimeout(() -> {
			abortReason.compareAndSet(null, RequestStatus.TIMEOUT);
			worker.interrupt();
		});
		emitter.onError(error -> {
			abortReason.compareAndSet(null, RequestStatus.CANCELLED);
			worker.interrupt();
		});
		worker.start();
		return ResponseEntity.ok().header("X-Accel-Buffering", "no").body(emitter);
	}

	private void answer(ChatBackend.Turn turn, SseEmitter emitter, AtomicReference<RequestStatus> abortReason) {
		try {
			ChatBackend.CompletionResult result;
			try {
				result = generate(turn, emitter, abortReason);
			}
			finally {
				// 성공 저장이 실패해도 실패 이력까지 확정한 뒤 한 번만 해제한다.
				turn.finish();
			}
			if (result.saved()) {
				sendDoneQuietly(emitter, result.donePayload());
			}
			else if (abortReason.get() == null) {
				sendError(emitter);
			}
		}
		finally {
			completeQuietly(emitter);
		}
	}

	private ChatBackend.CompletionResult generate(ChatBackend.Turn turn, SseEmitter emitter,
			AtomicReference<RequestStatus> abortReason) {
		long startedAt = System.nanoTime();
		try {
			checkConnected(abortReason);
			sendEvent(emitter, SseEmitter.event().comment("connected"), abortReason);
			var context = history.prepare(turn.history(), turn.prompt());
			var answer = new StringBuilder();
			modal.stream(context, text -> {
				checkConnected(abortReason);
				sendEvent(emitter, SseEmitter.event().name("token").data(Map.of("text", text)), abortReason);
				answer.append(text);
			});
			checkConnected(abortReason);
			return turn.complete(context, answer.toString(), elapsedMs(startedAt));
		}
		catch (IOException | InterruptedException | RuntimeException e) {
			// JDBC 트랜잭션이 인터럽트 상태 때문에 실패하지 않도록 종료 기록 전에 임시 해제한다.
			boolean interrupted = Thread.interrupted() || e instanceof InterruptedException;
			try {
				RequestStatus status = resolveFailureStatus(abortReason.get(), e, interrupted);
				turn.fail(status, elapsedMs(startedAt));
				return ChatBackend.CompletionResult.discarded();
			}
			finally {
				if (interrupted) {
					Thread.currentThread().interrupt();
				}
			}
		}
	}

	private static void checkConnected(AtomicReference<RequestStatus> abortReason) throws ClientDisconnectedException {
		if (abortReason.get() != null || Thread.currentThread().isInterrupted()) {
			abortReason.compareAndSet(null, RequestStatus.CANCELLED);
			throw new ClientDisconnectedException();
		}
	}

	private static RequestStatus resolveFailureStatus(RequestStatus abort, Exception error, boolean wasInterrupted) {
		if (abort != null) {
			return abort;
		}
		if (error instanceof HttpTimeoutException
				|| error instanceof UncheckedIOException && error.getCause() instanceof HttpTimeoutException) {
			return RequestStatus.TIMEOUT;
		}
		return wasInterrupted ? RequestStatus.CANCELLED : RequestStatus.FAILED;
	}

	private static long elapsedMs(long startedAt) {
		return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
	}

	private void sendEvent(SseEmitter emitter, SseEmitter.SseEventBuilder event,
			AtomicReference<RequestStatus> abortReason) throws ClientDisconnectedException {
		try {
			emitter.send(event);
		}
		catch (IOException | IllegalStateException e) {
			abortReason.compareAndSet(null, RequestStatus.CANCELLED);
			throw new ClientDisconnectedException(e);
		}
	}

	private void sendDoneQuietly(SseEmitter emitter, Map<String, Object> payload) {
		try {
			emitter.send(SseEmitter.event().name("done").data(payload));
		}
		catch (IOException | IllegalStateException disconnected) {
			// 저장 완료 후 클라이언트가 먼저 닫았다면 완료 이벤트 전송 실패는 무시한다.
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

	private void completeQuietly(SseEmitter emitter) {
		try {
			emitter.complete();
		}
		catch (RuntimeException ignored) {
			// 시간 초과나 연결 해제로 이미 종료된 emitter는 다시 닫지 않는다.
		}
	}

	private static final class ClientDisconnectedException extends IOException {

		private ClientDisconnectedException() {
			super("클라이언트 연결 종료");
		}

		private ClientDisconnectedException(Throwable cause) {
			super("클라이언트 연결 종료", cause);
		}

	}

}
