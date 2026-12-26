package beyond.global;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

import beyond.persistence.Member;
import beyond.persistence.Member.MemberStatus;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

public class AuthenticatedMember implements UserDetails, CredentialsContainer, Serializable {

	private static final long serialVersionUID = 1L;

	private static final List<GrantedAuthority> AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_USER"));

	private final Long memberId;

	private final String loginId;

	private final String memberName;

	private final MemberStatus memberStatus;

	private String password;

	public AuthenticatedMember(Member member) {
		this(member.getMemberId(), member.getLoginId(), member.getMemberName(), member.getMemberStatus(),
				member.getPasswordHash());
	}

	public AuthenticatedMember(Long memberId, String loginId, String memberName, MemberStatus memberStatus,
			String password) {
		this.memberId = memberId;
		this.loginId = loginId;
		this.memberName = memberName;
		this.memberStatus = memberStatus;
		this.password = password;
	}

	public Long memberId() {
		return memberId;
	}

	public String loginId() {
		return loginId;
	}

	public String memberName() {
		return memberName;
	}

	public MemberStatus memberStatus() {
		return memberStatus;
	}

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return AUTHORITIES;
	}

	@Override
	public String getPassword() {
		return password;
	}

	@Override
	public String getUsername() {
		return loginId;
	}

	@Override
	public boolean isAccountNonExpired() {
		return true;
	}

	@Override
	public boolean isAccountNonLocked() {
		return memberStatus != MemberStatus.LOCKED;
	}

	@Override
	public boolean isCredentialsNonExpired() {
		return true;
	}

	@Override
	public boolean isEnabled() {
		return memberStatus == MemberStatus.ACTIVE;
	}

	@Override
	public void eraseCredentials() {
		this.password = null;
	}

	@Override
	public String toString() {
		return "AuthenticatedMember";
	}

}
