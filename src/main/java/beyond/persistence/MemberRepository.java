package beyond.persistence;

import java.util.Optional;
import org.springframework.data.repository.Repository;

public interface MemberRepository extends Repository<Member, Long> {

	<S extends Member> S save(S entity);

	Optional<Member> findByLoginId(String loginId);

	boolean existsByMemberIdAndMemberStatus(Long memberId, Member.MemberStatus memberStatus);

}
