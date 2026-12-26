package beyond.global;

import java.time.Instant;

import beyond.persistence.Member;
import beyond.persistence.Member.MemberStatus;
import beyond.persistence.MemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("db")
@RequiredArgsConstructor
public class MemberAuthService implements UserDetailsService {

	private final MemberRepository members;

	@Override
	@Transactional(readOnly = true)
	public UserDetails loadUserByUsername(String username) {
		if (username == null) {
			throw new UsernameNotFoundException("회원을 찾을 수 없습니다.");
		}
		String normalized = username.trim();
		if (normalized.isEmpty()) {
			throw new UsernameNotFoundException("회원을 찾을 수 없습니다.");
		}
		Member member = members.findByLoginId(normalized)
			.orElseThrow(() -> new UsernameNotFoundException("회원을 찾을 수 없습니다."));
		return new AuthenticatedMember(member);
	}

	@Transactional
	public boolean recordLogin(Long memberId) {
		return members.recordLogin(memberId, MemberStatus.ACTIVE, Instant.now()) == 1;
	}

	@Transactional(readOnly = true)
	public boolean isActive(Long memberId) {
		return members.existsByMemberIdAndMemberStatus(memberId, MemberStatus.ACTIVE);
	}

}
