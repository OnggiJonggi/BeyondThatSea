package beyond.chat;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/session")
@RequiredArgsConstructor
class SessionController {

	private final ObjectProvider<ChatSession> sessions;

	private final CsrfTokenRepository tokens;

	private final CsrfTokenRequestHandler handler;

	@GetMapping
	SessionInfo current(CsrfToken token) {
		return new SessionInfo(sessions.getObject().messages(), token.getToken());
	}

	@PostMapping("/new")
	SessionInfo startNew(HttpServletRequest request, HttpServletResponse response) {
		request.getSession().invalidate();
		// CSRF 필터가 읽은 토큰은 이전 세션에 속하므로 새 쿠키와 토큰을 함께 발급한다.
		handler.handle(request, response, tokens.loadDeferredToken(request, response));
		return current((CsrfToken) request.getAttribute(CsrfToken.class.getName()));
	}

	record SessionInfo(List<ChatSession.DisplayMessage> messages, String csrfToken) {
	}

}
