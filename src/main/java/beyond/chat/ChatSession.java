package beyond.chat;

import java.util.ArrayList;
import java.util.List;

import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.SessionScope;

@Component
@SessionScope(proxyMode = ScopedProxyMode.NO)
class ChatSession {

	private final List<DisplayMessage> transcript = new ArrayList<>();

	private List<ChatMessage> history = List.of();

	private boolean busy;

	synchronized List<DisplayMessage> messages() {
		return List.copyOf(transcript);
	}

	synchronized boolean tryBegin() {
		if (busy) {
			return false;
		}
		busy = true;
		return true;
	}

	synchronized List<ChatMessage> history() {
		return history;
	}

	synchronized void save(ChatQuestion question, List<ChatMessage> context, String answer) {
		var completed = new ArrayList<>(context);
		completed.add(new ChatMessage("assistant", answer));
		history = List.copyOf(completed);
		var names = question.attachments().stream().map(ChatQuestion.Attachment::name).toList();
		transcript.add(new DisplayMessage("user", question.message(), names));
		transcript.add(new DisplayMessage("assistant", answer, List.of()));
	}

	synchronized void finish() {
		busy = false;
	}

	record DisplayMessage(String role, String content, List<String> attachments) {
	}

}
