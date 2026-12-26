package beyond.chat;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/session")
@RequiredArgsConstructor
class SessionController {

	private final ChatBackend backend;

	@GetMapping
	SessionInfo current(HttpServletRequest request, HttpServletResponse response, CsrfToken token) {
		return backend.current(request, response, token);
	}

	@PostMapping("/new")
	ResponseEntity<SessionInfo> startNew(HttpServletRequest request, HttpServletResponse response) {
		return backend.startNew(request, response);
	}

}
