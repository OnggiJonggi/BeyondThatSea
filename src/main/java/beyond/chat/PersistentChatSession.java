package beyond.chat;

import java.io.Serializable;
import java.util.List;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.SessionScope;

@Component
@Profile("db")
@SessionScope(proxyMode = ScopedProxyMode.NO)
class PersistentChatSession implements Serializable {

	private static final long serialVersionUID = 1L;

	private final byte[] tokenKey = OpaqueIdCodec.newKey();

	private Long conversationId;

	private transient boolean busy;

	private String emptyVersion = UUID.randomUUID().toString();

	private transient Long cachedHeadId;

	private transient List<ChatMessage> cachedPrefix;

	synchronized String emptyVersion() {
		return emptyVersion;
	}

	// 마지막 질답은 수정될 수 있으므로 그 직전까지의 모델 입력만 재사용한다.
	synchronized void cachePrefix(Long headId, List<ChatMessage> context) {
		cachedHeadId = headId;
		cachedPrefix = headId == null ? null : List.copyOf(context.subList(0, context.size() - 1));
	}

	synchronized List<ChatMessage> cachedPrefix(Long headId) {
		return headId != null && headId.equals(cachedHeadId) ? cachedPrefix : null;
	}

	synchronized Long conversationId() {
		return conversationId;
	}

	synchronized void setConversationId(Long conversationId) {
		this.conversationId = conversationId;
		cachedHeadId = null;
		cachedPrefix = null;
	}

	byte[] tokenKey() {
		return tokenKey;
	}

	synchronized boolean tryBegin() {
		if (busy) {
			return false;
		}
		busy = true;
		return true;
	}

	synchronized void finish() {
		busy = false;
	}

	synchronized String tryClearConversation() {
		if (busy) {
			return null;
		}
		setConversationId(null);
		emptyVersion = UUID.randomUUID().toString();
		return emptyVersion;
	}

}
