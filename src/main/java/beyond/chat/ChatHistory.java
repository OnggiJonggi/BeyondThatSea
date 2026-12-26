package beyond.chat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ChatHistory {

	private static final int HISTORY_LIMIT_TOKENS = 8192;

	private static final int RECENT_TOKENS = 2048;

	private static final Encoding ENCODING = Encodings.newLazyEncodingRegistry().getEncoding(EncodingType.O200K_BASE);

	private final ModalClient modal;

	static int countTokens(String text) {
		return ENCODING.countTokensOrdinary(text);
	}

	List<ChatMessage> prepare(List<ChatMessage> history, ChatMessage question)
			throws IOException, InterruptedException {
		var messages = new ArrayList<>(history);
		// 새 질문은 압축 대상에서 제외하고, 한 번에 여러 구간이 쌓인 경우 순서대로 요약한다.
		while (messages.stream().mapToInt(message -> countTokens(message.content())).sum() > HISTORY_LIMIT_TOKENS) {
			var oldest = removeOldest(messages);
			var summary = modal.summarize(oldest);
			messages.addFirst(new ChatMessage("user", "[이전 대화 요약]\n" + summary));
		}
		messages.add(question);
		return messages;
	}

	private List<ChatMessage> removeOldest(List<ChatMessage> messages) {
		int remaining = HISTORY_LIMIT_TOKENS - RECENT_TOKENS;
		var oldest = new ArrayList<ChatMessage>();
		var iterator = messages.listIterator();
		while (remaining > 0 && iterator.hasNext()) {
			var message = iterator.next();
			var encoded = ENCODING.encodeOrdinary(message.content(), remaining);
			if (encoded.isTruncated()) {
				// UTF-8 문자가 토큰 경계에 걸리면 완전한 문자까지만 요약하고 나머지는 원문 그대로 남긴다.
				String prefix = ENCODING.decode(encoded.getTokens());
				if (!prefix.isEmpty()) {
					oldest.add(new ChatMessage(message.role(), prefix));
					iterator.set(new ChatMessage(message.role(), message.content().substring(prefix.length())));
				}
				break;
			}
			oldest.add(message);
			iterator.remove();
			remaining -= encoded.getTokens().size();
		}
		return oldest;
	}

}
