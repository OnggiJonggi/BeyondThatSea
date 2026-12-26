package beyond.chat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.OptionalLong;

import beyond.global.AuthenticatedMember;
import beyond.global.MemberAuthService;
import beyond.persistence.ConversationService;
import beyond.persistence.ConversationService.Attempt;
import beyond.persistence.ConversationService.Completion;
import beyond.persistence.ConversationService.DisplayFile;
import beyond.persistence.ConversationService.DisplayTurn;
import beyond.persistence.ConversationService.FileInput;
import beyond.persistence.ConversationService.History;
import beyond.persistence.ConversationService.Question;
import beyond.persistence.ConversationService.StaleConversationException;
import beyond.persistence.ConversationService.StaleRevisionTargetException;
import beyond.persistence.ConversationService.Transcript;
import beyond.persistence.InferenceRequest.ProviderType;
import beyond.persistence.InferenceRequest.RequestStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.stereotype.Component;

@Component
@Profile("db")
@RequiredArgsConstructor
class PersistentChatBackend implements ChatBackend {

	private static final int MAX_TITLE_CODE_POINTS = 60;

	private static final String DEFAULT_TITLE = "새 대화";

	private static final String TURN_PURPOSE = "turn";

	private static final String ATTACHMENT_PURPOSE = "attachment";

	private final ObjectProvider<PersistentChatSession> sessions;

	private final ConversationService conversations;

	private final MemberAuthService memberAuth;

	private final ModalClient modal;

	private final CsrfTokenRepository tokens;

	private final CsrfTokenRequestHandler handler;

	@Override
	public SessionInfo current(HttpServletRequest request, HttpServletResponse response, CsrfToken token) {
		AuthenticatedMember member = currentMember();
		if (member == null) {
			return SessionInfo.unauthenticated(token.getToken());
		}
		if (!memberAuth.isActive(member.memberId())) {
			CsrfToken rotated = invalidateAndRotateCsrf(request, response);
			return SessionInfo.unauthenticated(rotated.getToken());
		}
		PersistentChatSession chatSession = sessions.getObject();
		String emptyVersion = chatSession.emptyVersion();
		Long conversationId = chatSession.conversationId();
		if (conversationId == null) {
			return SessionInfo.authenticated(List.of(), token.getToken(), member.memberName(), emptyVersion);
		}
		try {
			Transcript transcript = conversations.transcript(member.memberId(), conversationId);
			List<ChatSession.DisplayMessage> messages = toDisplayMessages(chatSession.tokenKey(), member.memberId(),
					conversationId, transcript);
			String version = messages.isEmpty() ? emptyVersion : messages.getLast().turnId();
			return SessionInfo.authenticated(messages, token.getToken(), member.memberName(), version);
		}
		catch (NoSuchElementException missing) {
			if (!memberAuth.isActive(member.memberId())) {
				CsrfToken rotated = invalidateAndRotateCsrf(request, response);
				return SessionInfo.unauthenticated(rotated.getToken());
			}
			synchronized (chatSession) {
				if (conversationId.equals(chatSession.conversationId())) {
					chatSession.tryClearConversation();
				}
				return SessionInfo.authenticated(List.of(), token.getToken(), member.memberName(),
						chatSession.emptyVersion());
			}
		}
	}

	@Override
	public ResponseEntity<SessionInfo> startNew(HttpServletRequest request, HttpServletResponse response) {
		AuthenticatedMember member = currentMember();
		if (member == null) {
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
		}
		if (!memberAuth.isActive(member.memberId())) {
			invalidateSessionOnly(request);
			return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
		}
		PersistentChatSession chatSession = sessions.getObject();
		String version = chatSession.tryClearConversation();
		if (version == null) {
			return ResponseEntity.status(HttpStatus.CONFLICT).build();
		}
		CsrfToken token = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
		return ResponseEntity.ok(SessionInfo.authenticated(List.of(), token.getToken(), member.memberName(), version));
	}

	@Override
	public BeginResult begin(HttpServletRequest request, HttpServletResponse response, ChatQuestion question) {
		AuthenticatedMember member = currentMember();
		if (member == null) {
			return BeginResult.rejected(HttpStatus.UNAUTHORIZED);
		}
		if (!memberAuth.isActive(member.memberId())) {
			invalidateSessionOnly(request);
			return BeginResult.rejected(HttpStatus.UNAUTHORIZED);
		}
		PersistentChatSession chatSession = sessions.getObject();
		if (!chatSession.tryBegin()) {
			return BeginResult.rejected(HttpStatus.CONFLICT);
		}
		boolean started = false;
		try {
			Long conversationId = chatSession.conversationId();
			String version = request.getHeader(VERSION_HEADER);
			Long expectedHeadId = null;
			if (!chatSession.emptyVersion().equals(version)) {
				if (conversationId == null) {
					return BeginResult.rejected(HttpStatus.CONFLICT);
				}
				OptionalLong decoded = OpaqueIdCodec.decode(chatSession.tokenKey(), TURN_PURPOSE, member.memberId(),
						conversationId, version);
				if (decoded.isEmpty()) {
					return BeginResult.rejected(HttpStatus.CONFLICT);
				}
				expectedHeadId = decoded.getAsLong();
			}
			if (conversationId == null) {
				conversationId = conversations.create(member.memberId(), deriveTitle(question));
				chatSession.setConversationId(conversationId);
			}
			Attempt attempt = conversations.begin(member.memberId(), conversationId, expectedHeadId,
					toPersistenceQuestion(question.message(), question.attachments()), modal.model(),
					ProviderType.MODAL);
			byte[] tokenKey = chatSession.tokenKey();
			Turn turn = new PersistentTurn(chatSession, member.memberId(), conversationId, tokenKey, attempt);
			started = true;
			return BeginResult.started(turn);
		}
		catch (StaleConversationException stale) {
			return BeginResult.rejected(HttpStatus.CONFLICT);
		}
		catch (NoSuchElementException missing) {
			chatSession.setConversationId(null);
			if (!memberAuth.isActive(member.memberId())) {
				invalidateSessionOnly(request);
				return BeginResult.rejected(HttpStatus.UNAUTHORIZED);
			}
			return BeginResult.rejected(HttpStatus.NOT_FOUND);
		}
		finally {
			if (!started) {
				chatSession.finish();
			}
		}
	}

	@Override
	public BeginResult beginRevision(HttpServletRequest request, HttpServletResponse response, ChatRevision revision) {
		AuthenticatedMember member = currentMember();
		if (member == null) {
			return BeginResult.rejected(HttpStatus.UNAUTHORIZED);
		}
		if (!memberAuth.isActive(member.memberId())) {
			invalidateSessionOnly(request);
			return BeginResult.rejected(HttpStatus.UNAUTHORIZED);
		}
		PersistentChatSession chatSession = sessions.getObject();
		if (!chatSession.tryBegin()) {
			return BeginResult.rejected(HttpStatus.CONFLICT);
		}
		boolean started = false;
		try {
			Long conversationId = chatSession.conversationId();
			if (conversationId == null) {
				return BeginResult.rejected(HttpStatus.NOT_FOUND);
			}
			byte[] tokenKey = chatSession.tokenKey();
			OptionalLong targetTurnId = OpaqueIdCodec.decode(tokenKey, TURN_PURPOSE, member.memberId(), conversationId,
					revision.targetTurnId());
			if (targetTurnId.isEmpty()) {
				return BeginResult.rejected(HttpStatus.BAD_REQUEST);
			}
			List<Long> removedAttachmentIds = decodeAttachmentIds(tokenKey, member.memberId(), conversationId,
					revision.removedAttachmentIds());
			if (removedAttachmentIds == null) {
				return BeginResult.rejected(HttpStatus.BAD_REQUEST);
			}
			Attempt attempt = conversations.beginRevision(member.memberId(), conversationId, targetTurnId.getAsLong(),
					toPersistenceQuestion(revision.message(), revision.attachments()), removedAttachmentIds,
					modal.model(), ProviderType.MODAL);
			Turn turn = new PersistentTurn(chatSession, member.memberId(), conversationId, tokenKey, attempt);
			started = true;
			return BeginResult.started(turn);
		}
		catch (StaleRevisionTargetException stale) {
			return BeginResult.rejected(HttpStatus.CONFLICT);
		}
		catch (IllegalArgumentException invalid) {
			return BeginResult.rejected(HttpStatus.BAD_REQUEST);
		}
		catch (NoSuchElementException missing) {
			chatSession.setConversationId(null);
			if (!memberAuth.isActive(member.memberId())) {
				invalidateSessionOnly(request);
				return BeginResult.rejected(HttpStatus.UNAUTHORIZED);
			}
			return BeginResult.rejected(HttpStatus.NOT_FOUND);
		}
		finally {
			if (!started) {
				chatSession.finish();
			}
		}
	}

	CsrfToken invalidateAndRotateCsrf(HttpServletRequest request, HttpServletResponse response) {
		invalidateSessionOnly(request);
		tokens.saveToken(null, request, response);
		handler.handle(request, response, tokens.loadDeferredToken(request, response));
		return (CsrfToken) request.getAttribute(CsrfToken.class.getName());
	}

	private void invalidateSessionOnly(HttpServletRequest request) {
		HttpSession session = request.getSession(false);
		if (session != null) {
			session.invalidate();
		}
		SecurityContextHolder.clearContext();
	}

	private AuthenticatedMember currentMember() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || !authentication.isAuthenticated()) {
			return null;
		}
		if (authentication.getPrincipal() instanceof AuthenticatedMember member) {
			return member;
		}
		return null;
	}

	static String deriveTitle(ChatQuestion question) {
		String source = normalizeWhitespace(question.message());
		if (source.isEmpty() && !question.attachments().isEmpty()) {
			source = normalizeWhitespace(question.attachments().getFirst().name());
		}
		if (source.isEmpty()) {
			return DEFAULT_TITLE;
		}
		String truncated = truncateCodePoints(source, MAX_TITLE_CODE_POINTS);
		return truncated.isEmpty() ? DEFAULT_TITLE : truncated;
	}

	private static String normalizeWhitespace(String value) {
		if (value == null) {
			return "";
		}
		return value.strip().replaceAll("\\s+", " ");
	}

	private static String truncateCodePoints(String text, int maxCodePoints) {
		if (text.codePointCount(0, text.length()) <= maxCodePoints) {
			return text;
		}
		int endIndex = text.offsetByCodePoints(0, maxCodePoints);
		return text.substring(0, endIndex).stripTrailing();
	}

	private static Question toPersistenceQuestion(String message, List<ChatQuestion.Attachment> attachments) {
		List<FileInput> files = attachments.stream().map(file -> new FileInput(file.name(), file.content())).toList();
		return new Question(message, files);
	}

	private static List<Long> decodeAttachmentIds(byte[] key, long memberId, long conversationId, List<String> tokens) {
		var ids = new ArrayList<Long>(tokens.size());
		var seen = new HashSet<Long>(tokens.size());
		for (String token : tokens) {
			OptionalLong decoded = OpaqueIdCodec.decode(key, ATTACHMENT_PURPOSE, memberId, conversationId, token);
			if (decoded.isEmpty() || !seen.add(decoded.getAsLong())) {
				return null;
			}
			ids.add(decoded.getAsLong());
		}
		return List.copyOf(ids);
	}

	private static List<ChatSession.DisplayAttachment> encodeAttachments(byte[] key, long memberId, long conversationId,
			List<DisplayFile> files) {
		return files.stream()
			.map(file -> new ChatSession.DisplayAttachment(
					OpaqueIdCodec.encode(key, ATTACHMENT_PURPOSE, memberId, conversationId, file.id()), file.name()))
			.toList();
	}

	private static List<ChatSession.DisplayMessage> toDisplayMessages(byte[] key, long memberId, long conversationId,
			Transcript transcript) {
		var messages = new ArrayList<ChatSession.DisplayMessage>(transcript.turns().size() * 2);
		for (var turn : transcript.turns()) {
			String encodedTurnId = OpaqueIdCodec.encode(key, TURN_PURPOSE, memberId, conversationId, turn.id());
			List<String> fileNames = turn.files().stream().map(DisplayFile::name).toList();
			List<ChatSession.DisplayAttachment> attachmentItems = encodeAttachments(key, memberId, conversationId,
					turn.files());
			messages.add(
					new ChatSession.DisplayMessage("user", turn.question(), fileNames, encodedTurnId, attachmentItems));
			messages.add(new ChatSession.DisplayMessage("assistant", turn.answer(), List.of(), encodedTurnId, null));
		}
		return List.copyOf(messages);
	}

	private static ChatMessage toModelPrompt(Question question) {
		List<ChatQuestion.Attachment> files = question.files()
			.stream()
			.map(file -> new ChatQuestion.Attachment(file.name(), file.content()))
			.toList();
		return new ChatMessage("user", ChatQuestion.formatForModel(question.text(), files));
	}

	private static List<ChatMessage> toModelHistory(PersistentChatSession session, History history) {
		var turns = history.turns();
		var prefix = session.cachedPrefix(history.headId());
		if (prefix != null) {
			return prefix;
		}
		var messages = new ArrayList<ChatMessage>();
		if (turns.size() >= 2) {
			prefix = session.cachedPrefix(turns.get(turns.size() - 2).id());
			if (prefix != null) {
				messages.addAll(prefix);
				turns = List.of(turns.getLast());
			}
		}
		for (var turn : turns) {
			List<ChatQuestion.Attachment> files = turn.files()
				.stream()
				.map(file -> new ChatQuestion.Attachment(file.name(), file.content()))
				.toList();
			messages.add(new ChatMessage("user", ChatQuestion.formatForModel(turn.question(), files)));
			messages.add(new ChatMessage("assistant", turn.answer()));
		}
		return List.copyOf(messages);
	}

	private final class PersistentTurn implements Turn {

		private final PersistentChatSession chatSession;

		private final long memberId;

		private final long conversationId;

		private final byte[] tokenKey;

		private final Attempt attempt;

		private PersistentTurn(PersistentChatSession chatSession, long memberId, long conversationId, byte[] tokenKey,
				Attempt attempt) {
			this.chatSession = chatSession;
			this.memberId = memberId;
			this.conversationId = conversationId;
			this.tokenKey = tokenKey;
			this.attempt = attempt;
		}

		@Override
		public List<ChatMessage> history() {
			return toModelHistory(chatSession, attempt.history());
		}

		@Override
		public ChatMessage prompt() {
			return toModelPrompt(attempt.question());
		}

		@Override
		public CompletionResult complete(List<ChatMessage> context, String answer, long durationMs) {
			int tokenCount = ChatHistory.countTokens(context.getLast().content()) + ChatHistory.countTokens(answer);
			Completion completion = conversations.completeTurn(attempt, answer, tokenCount, durationMs);
			if (completion.status() != RequestStatus.SUCCESS || completion.turn() == null) {
				return CompletionResult.discarded();
			}
			chatSession.cachePrefix(attempt.history().headId(), context);
			DisplayTurn turn = completion.turn();
			String encodedTurnId = OpaqueIdCodec.encode(tokenKey, TURN_PURPOSE, memberId, conversationId, turn.id());
			List<ChatSession.DisplayAttachment> attachmentItems = encodeAttachments(tokenKey, memberId, conversationId,
					turn.files());
			return CompletionResult.saved(
					Map.of("chatVersion", encodedTurnId, "turnId", encodedTurnId, "attachmentItems", attachmentItems));
		}

		@Override
		public void fail(RequestStatus status, long durationMs) {
			conversations.fail(attempt, status, durationMs);
		}

		@Override
		public void finish() {
			chatSession.finish();
		}

	}

}
