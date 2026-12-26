package beyond.chat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.context.annotation.Profile;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.SessionScope;

@Component
@Profile("!db")
@SessionScope(proxyMode = ScopedProxyMode.NO)
class ChatSession {

	private final List<DisplayMessage> transcript = new ArrayList<>();

	private List<ChatMessage> history = List.of();

	private boolean busy;

	private String version = UUID.randomUUID().toString();

	synchronized SessionInfo snapshot(String csrfToken) {
		return SessionInfo.noAuth(List.copyOf(transcript), csrfToken, version);
	}

	synchronized boolean tryBegin(String expectedVersion) {
		if (busy || !version.equals(expectedVersion)) {
			return false;
		}
		busy = true;
		return true;
	}

	synchronized List<ChatMessage> history() {
		return history;
	}

	synchronized String save(ChatQuestion question, List<ChatMessage> context, String answer) {
		var completed = new ArrayList<>(context);
		completed.add(new ChatMessage("assistant", answer));
		history = List.copyOf(completed);
		var names = question.attachments().stream().map(ChatQuestion.Attachment::name).toList();
		transcript.add(new DisplayMessage("user", question.message(), names));
		transcript.add(new DisplayMessage("assistant", answer, List.of()));
		version = UUID.randomUUID().toString();
		return version;
	}

	synchronized void finish() {
		busy = false;
	}

	record DisplayMessage(String role, String content, List<String> attachments,
			@JsonInclude(JsonInclude.Include.NON_NULL) String turnId,
			@JsonInclude(JsonInclude.Include.NON_NULL) List<DisplayAttachment> attachmentItems) {

		DisplayMessage(String role, String content, List<String> attachments) {
			this(role, content, attachments, null, null);
		}

		@Override
		public String toString() {
			return "DisplayMessage";
		}

	}

	record DisplayAttachment(String id, String name) {

		@Override
		public String toString() {
			return "DisplayAttachment";
		}

	}

}
