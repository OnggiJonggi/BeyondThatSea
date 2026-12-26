package beyond.chat;

import java.util.List;
import java.util.Map;

import beyond.persistence.InferenceRequest.RequestStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;

interface ChatBackend {

	String VERSION_HEADER = "X-Chat-Version";

	SessionInfo current(HttpServletRequest request, HttpServletResponse response, CsrfToken token);

	ResponseEntity<SessionInfo> startNew(HttpServletRequest request, HttpServletResponse response);

	BeginResult begin(HttpServletRequest request, HttpServletResponse response, ChatQuestion question);

	default BeginResult beginRevision(HttpServletRequest request, HttpServletResponse response, ChatRevision revision) {
		return BeginResult.rejected(HttpStatus.NOT_FOUND);
	}

	record BeginResult(Turn turn, HttpStatus errorStatus) {

		static BeginResult started(Turn turn) {
			return new BeginResult(turn, null);
		}

		static BeginResult rejected(HttpStatus status) {
			return new BeginResult(null, status);
		}

		boolean ok() {
			return turn != null;
		}

	}

	record CompletionResult(boolean saved, Map<String, Object> donePayload) {

		static CompletionResult saved(Map<String, Object> donePayload) {
			return new CompletionResult(true, donePayload);
		}

		static CompletionResult discarded() {
			return new CompletionResult(false, Map.of());
		}

	}

	interface Turn {

		List<ChatMessage> history();

		ChatMessage prompt();

		CompletionResult complete(List<ChatMessage> context, String answer, long durationMs);

		void fail(RequestStatus status, long durationMs);

		void finish();

	}

}
