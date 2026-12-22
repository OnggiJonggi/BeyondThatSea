package beyond.chat;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ChatHistoryTests {

	private final ModalClient modal = mock(ModalClient.class);

	private final ChatHistory history = new ChatHistory(modal);

	private final ChatMessage question = new ChatMessage("user", "새 질문");

	@Test
	void passesExactlyEightKUnchangedEvenWhenNextQuestionWouldExceedLimit() throws Exception {
		var user = new ChatMessage("user", " a".repeat(6144));
		var assistant = new ChatMessage("assistant", " b".repeat(2048));

		assertThat(history.prepare(List.of(user, assistant), question)).containsExactly(user, assistant, question);
		verifyNoInteractions(modal);
	}

	@Test
	void keepsWholeUnicodeCharacterAcrossSplitAndPreservesRole() throws Exception {
		var user = new ChatMessage("user", " x".repeat(6143));
		var assistant = new ChatMessage("assistant", "🌊한글" + " y".repeat(2048));
		when(modal.summarize(anyList())).thenReturn("요약");

		var result = history.prepare(List.of(user, assistant), question);

		verify(modal).summarize(List.of(user));
		assertThat(result).endsWith(assistant, question);
	}

	@Test
	void compressesMultipleBlocksWithoutSummarizingRecentTailOrNewQuestion() throws Exception {
		var user = new ChatMessage("user", " x".repeat(12288));
		var tail = new ChatMessage("assistant", " y".repeat(2048));
		when(modal.summarize(anyList())).thenReturn("첫 요약", "둘째 요약");

		var result = history.prepare(List.of(user, tail), question);

		verify(modal, times(2)).summarize(anyList());
		assertThat(result.getFirst().content()).contains("둘째 요약");
		assertThat(result).endsWith(tail, question);
	}

}
