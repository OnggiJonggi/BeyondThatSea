package beyond.chat;

import java.util.List;
import java.util.Map;

import beyond.persistence.InferenceRequest.RequestStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.stereotype.Component;

@Component
@Profile("!db")
@RequiredArgsConstructor
class SessionChatBackend implements ChatBackend {

	private final ObjectProvider<ChatSession> sessions;

	private final CsrfTokenRepository tokens;

	private final CsrfTokenRequestHandler handler;

	@Override
	public SessionInfo current(HttpServletRequest request, HttpServletResponse response, CsrfToken token) {
		return sessions.getObject().snapshot(token.getToken());
	}

	@Override
	public ResponseEntity<SessionInfo> startNew(HttpServletRequest request, HttpServletResponse response) {
		request.getSession().invalidate();
		// CSRF 필터가 읽은 토큰은 이전 세션에 속하므로 새 쿠키와 토큰을 함께 발급한다.
		handler.handle(request, response, tokens.loadDeferredToken(request, response));
		CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
		return ResponseEntity.ok(sessions.getObject().snapshot(token.getToken()));
	}

	@Override
	public BeginResult begin(HttpServletRequest request, HttpServletResponse response, ChatQuestion question) {
		var session = sessions.getObject();
		if (!session.tryBegin(request.getHeader(VERSION_HEADER))) {
			return BeginResult.rejected(HttpStatus.CONFLICT);
		}
		List<ChatMessage> history = session.history();
		ChatMessage prompt = question.forModel();
		return BeginResult.started(new Turn() {

			@Override
			public List<ChatMessage> history() {
				return history;
			}

			@Override
			public ChatMessage prompt() {
				return prompt;
			}

			@Override
			public CompletionResult complete(List<ChatMessage> context, String answer, long durationMs) {
				return CompletionResult.saved(Map.of("chatVersion", session.save(question, context, answer)));
			}

			@Override
			public void fail(RequestStatus status, long durationMs) {
				// 세션 모드는 저장에 성공한 질답만 기록한다.
			}

			@Override
			public void finish() {
				session.finish();
			}

		});
	}

}
