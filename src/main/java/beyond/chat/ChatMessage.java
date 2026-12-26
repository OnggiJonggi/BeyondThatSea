package beyond.chat;

record ChatMessage(String role, String content) {

	@Override
	public String toString() {
		return "ChatMessage";
	}

}
