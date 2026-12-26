package beyond.persistence;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface MemberRepository extends Repository<Member, Long> {

	<S extends Member> S save(S entity);

	@Modifying
	@Query("""
			update Member m set m.lastLoginAt = :now, m.updatedAt = :now
			where m.memberId = :memberId and m.memberStatus = :status
			""")
	int recordLogin(Long memberId, Member.MemberStatus status, Instant now);

	Optional<Member> findByLoginId(String loginId);

	boolean existsByMemberIdAndMemberStatus(Long memberId, Member.MemberStatus memberStatus);

}
