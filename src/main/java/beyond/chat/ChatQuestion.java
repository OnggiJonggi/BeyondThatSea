package beyond.chat;

import java.util.List;
import java.util.Locale;
import java.util.Set;

record ChatQuestion(String message, List<Attachment> attachments) {

	ChatQuestion {
		attachments = attachments == null ? List.of() : attachments;
	}

	boolean valid() {
		return message != null && (!message.isBlank() || !attachments.isEmpty())
				&& attachments.stream().allMatch(file -> file != null && file.valid());
	}

	ChatMessage forModel() {
		if (attachments.isEmpty()) {
			return new ChatMessage("user", message);
		}
		var content = new StringBuilder();
		for (var file : attachments) {
			content.append("[첨부파일: ").append(file.name()).append("]\n").append(file.content()).append("\n\n");
		}
		return new ChatMessage("user", content.append("[질문]\n").append(message).toString());
	}

	record Attachment(String name, String content) {

		private static final Set<String> EXTENSIONS = Set.of("txt", "csv", "tsv", "md", "log", "json", "xml", "yaml",
				"yml", "html", "css", "js", "ts", "py", "java", "sql");

		boolean valid() {
			if (name == null || content == null) {
				return false;
			}
			int dot = name.lastIndexOf('.');
			return dot >= 0 && EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
		}
	}
}
