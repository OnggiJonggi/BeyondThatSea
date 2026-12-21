package beyond.chat;

import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.SessionScope;

@Component
@SessionScope
class ChatSession {

	private final AtomicBoolean used = new AtomicBoolean();

	boolean used() {
		return used.get();
	}

	boolean tryUse() {
		return used.compareAndSet(false, true);
	}

}
