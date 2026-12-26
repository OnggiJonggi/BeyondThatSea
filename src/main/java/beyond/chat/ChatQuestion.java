package beyond.chat;

import java.util.List;
import java.util.Locale;
import java.util.Set;

record ChatQuestion(String message, List<Attachment> attachments) {

	ChatQuestion {
		attachments = attachments == null ? List.of() : attachments;
	}

	boolean valid() {
		return message != null && message.indexOf('\0') < 0 && (!message.isBlank() || !attachments.isEmpty())
				&& attachments.stream().allMatch(file -> file != null && file.valid());
	}

	ChatMessage forModel() {
		return new ChatMessage("user", formatForModel(message, attachments));
	}

	static String formatForModel(String message, List<Attachment> attachments) {
		if (attachments.isEmpty()) {
			return message;
		}
		var content = new StringBuilder();
		for (var file : attachments) {
			content.append("[첨부파일: ").append(file.name()).append("]\n").append(file.content()).append("\n\n");
		}
		return content.append("[질문]\n").append(message).toString();
	}

	@Override
	public String toString() {
		return "ChatQuestion";
	}

	record Attachment(String name, String content) {

		private static final int MAX_NAME_CODE_POINTS = 255;

		private static final Set<String> EXTENSIONS = Set.of("txt", "csv", "tsv", "md", "log", "json", "xml", "yaml",
				"yml", "html", "css", "js", "ts", "py", "java", "sql");

		boolean valid() {
			if (name == null || content == null || name.indexOf('\0') >= 0 || content.indexOf('\0') >= 0) {
				return false;
			}
			if (name.isBlank() || name.codePointCount(0, name.length()) > MAX_NAME_CODE_POINTS) {
				return false;
			}
			int dot = name.lastIndexOf('.');
			return dot >= 0 && EXTENSIONS.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
		}

		@Override
		public String toString() {
			return "Attachment";
		}

	}

}
