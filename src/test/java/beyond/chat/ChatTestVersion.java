package beyond.chat;

import java.net.http.HttpResponse;

import tools.jackson.databind.ObjectMapper;

final class ChatTestVersion {

	private static final String DONE = "event:done\ndata:";

	private ChatTestVersion() {
	}

	static String read(ObjectMapper json, HttpResponse<String> response, String previous) {
		if (response.statusCode() != 200) {
			return previous;
		}
		String body = response.body();
		int done = body.indexOf(DONE);
		if (done >= 0) {
			return json.readTree(body.substring(done + DONE.length()).strip()).get("chatVersion").asString();
		}
		if (body.startsWith("{")) {
			return json.readTree(body).path("chatVersion").asString("anonymous");
		}
		return previous;
	}

}
