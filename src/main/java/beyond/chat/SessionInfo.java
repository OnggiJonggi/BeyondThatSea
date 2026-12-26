package beyond.chat;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

record SessionInfo(List<ChatSession.DisplayMessage> messages, String csrfToken, boolean authRequired,
		boolean authenticated, @JsonInclude(JsonInclude.Include.NON_NULL) String memberName,
		@JsonInclude(JsonInclude.Include.NON_NULL) String chatVersion) {

	static SessionInfo noAuth(List<ChatSession.DisplayMessage> messages, String csrfToken, String version) {
		return new SessionInfo(messages, csrfToken, false, false, null, version);
	}

	static SessionInfo unauthenticated(String csrfToken) {
		return new SessionInfo(List.of(), csrfToken, true, false, null, null);
	}

	static SessionInfo authenticated(List<ChatSession.DisplayMessage> messages, String csrfToken, String memberName,
			String version) {
		return new SessionInfo(messages, csrfToken, true, true, memberName, version);
	}

	@Override
	public String toString() {
		return "SessionInfo";
	}

}
