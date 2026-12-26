package beyond.chat;

import java.util.List;
import java.util.Map;

import beyond.global.AuthenticatedMember;
import beyond.global.MemberAuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("db")
@RequestMapping("/api/auth")
@RequiredArgsConstructor
class AuthController {

	private static final String LOGIN_FAILED_MESSAGE = "아이디 또는 비밀번호가 올바르지 않습니다.";

	private final AuthenticationManager authenticationManager;

	private final SecurityContextRepository securityContextRepository;

	private final ObjectProvider<PersistentChatSession> sessions;

	private final PersistentChatBackend backend;

	private final MemberAuthService memberAuth;

	private final CsrfTokenRepository tokens;

	private final CsrfTokenRequestHandler handler;

	@PostMapping("/login")
	ResponseEntity<?> login(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
		if (body == null || body.loginId() == null || body.loginId().isBlank() || body.password() == null
				|| body.password().isBlank()) {
			return ResponseEntity.badRequest().build();
		}
		Authentication authentication;
		try {
			authentication = authenticationManager.authenticate(
					UsernamePasswordAuthenticationToken.unauthenticated(body.loginId().trim(), body.password()));
		}
		catch (AuthenticationException failed) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", LOGIN_FAILED_MESSAGE));
		}
		AuthenticatedMember member = (AuthenticatedMember) authentication.getPrincipal();
		member.eraseCredentials();
		if (!memberAuth.recordLogin(member.memberId())) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", LOGIN_FAILED_MESSAGE));
		}
		// 재로그인 전의 추론 작업이 새 세션의 잠금이나 요약을 변경할 수 없도록 객체도 교체한다.
		request.getSession().invalidate();
		request.getSession(true);
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		SecurityContextHolder.setContext(context);
		securityContextRepository.saveContext(context, request, response);
		String version = sessions.getObject().emptyVersion();
		tokens.saveToken(null, request, response);
		handler.handle(request, response, tokens.loadDeferredToken(request, response));
		CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
		return ResponseEntity.ok(SessionInfo.authenticated(List.of(), csrf.getToken(), member.memberName(), version));
	}

	@PostMapping("/logout")
	SessionInfo logout(HttpServletRequest request, HttpServletResponse response) {
		CsrfToken csrf = backend.invalidateAndRotateCsrf(request, response);
		return SessionInfo.unauthenticated(csrf.getToken());
	}

	record LoginRequest(String loginId, String password) {

		@Override
		public String toString() {
			return "LoginRequest";
		}

	}

}
