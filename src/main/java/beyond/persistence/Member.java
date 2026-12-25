package beyond.persistence;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "member", schema = "beyond")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Member {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	@Column(name = "member_id", nullable = false)
	private Long memberId;

	@Column(name = "login_id", nullable = false, length = 64)
	private String loginId;

	@Column(name = "password_hash", nullable = false, length = 255)
	private String passwordHash;

	@Column(name = "member_name", nullable = false, length = 100)
	private String memberName;

	@Enumerated(EnumType.STRING)
	@Column(name = "member_status", nullable = false, length = 16)
	private MemberStatus memberStatus;

	@Column(name = "last_login_at")
	private Instant lastLoginAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	public Member(String loginId, String passwordHash, String memberName, Instant now) {
		this.loginId = loginId;
		this.passwordHash = passwordHash;
		this.memberName = memberName;
		this.memberStatus = MemberStatus.ACTIVE;
		this.createdAt = now;
		this.updatedAt = now;
	}

	public enum MemberStatus {

		ACTIVE, INACTIVE, LOCKED

	}

}
