package beyond.chat;

import java.util.HashSet;
import java.util.List;

record ChatRevision(String targetTurnId, String message, List<ChatQuestion.Attachment> attachments,
		List<String> removedAttachmentIds) {

	ChatRevision {
		attachments = attachments == null ? List.of() : attachments;
		removedAttachmentIds = removedAttachmentIds == null ? List.of() : removedAttachmentIds;
	}

	boolean valid() {
		if (targetTurnId == null || targetTurnId.isBlank()) {
			return false;
		}
		if (message == null || message.indexOf('\0') >= 0) {
			return false;
		}
		if (!attachments.stream().allMatch(file -> file != null && file.valid())) {
			return false;
		}
		var seen = new HashSet<String>(removedAttachmentIds.size());
		for (String id : removedAttachmentIds) {
			if (id == null || id.isBlank() || !seen.add(id)) {
				return false;
			}
		}
		return true;
	}

	@Override
	public String toString() {
		return "ChatRevision";
	}

}
