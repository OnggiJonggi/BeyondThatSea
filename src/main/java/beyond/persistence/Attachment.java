package beyond.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "attachment", schema = "beyond")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Attachment {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "attachment_id", nullable = false)
	private Long attachmentId;

	@Column(name = "chat_turn_id", nullable = false)
	private Long chatTurnId;

	@Column(name = "file_name", nullable = false, length = 255)
	private String fileName;

	@Column(name = "file_content", nullable = false, columnDefinition = "text")
	private String fileContent;

	@Column(name = "display_order", nullable = false)
	private int displayOrder;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "deleted_at")
	private Instant deletedAt;

	public Attachment(Long chatTurnId, String fileName, String fileContent, int displayOrder, Instant now) {
		this.chatTurnId = chatTurnId;
		this.fileName = fileName;
		this.fileContent = fileContent;
		this.displayOrder = displayOrder;
		this.createdAt = now;
	}

	public void markDeleted(Instant now) {
		deletedAt = now;
	}

}
