# 백엔드·DB 작업 지침

## 구조와 코드 작성

- Java 그룹과 루트 패키지 `beyond`를 유지한다. Eclipse Buildship 사용 시 프로젝트 폴더와 `rootProject.name`을 일치시킨다.
- Java 서식은 Spring Java Format을 따른다. 클래스·레코드는 `PascalCase`, 메서드·변수는 `lowerCamelCase`, 상수는 `UPPER_SNAKE_CASE`를 사용한다. 제어문에 중괄호를 사용하고 와일드카드 import를 피한다.
- 필수 의존성은 생성자와 `final` 필드로 주입한다. 단순 주입에는 `@RequiredArgsConstructor`, 단순 요청·응답 데이터에는 `record`를 우선한다.
- HTTP 요청·응답은 컨트롤러, 프로필별 세션 상태와 대화 저장 연동은 `ChatBackend`(`ChatSession`·`PersistentChatSession`), 공급자 요청과 응답 파싱은 `ModalClient`에 둔다.

## SQL·Flyway

- [DB 설계 안내](../docs/database/README.md), [물리 ERD](../docs/database/erd/chat-physical.md), 실제 마이그레이션을 대조하고 PostgreSQL 17과 Flyway 파싱 호환성을 확인한다.
- 마이그레이션은 `src/main/resources/db/migration/V<버전>__<설명>.sql`에 둔다. 적용된 파일의 내용·이름을 보존하고 실제 적용 상태를 확인한 뒤 새 버전을 추가한다.
- 업무 객체에 `beyond` 스키마를 명시하고 문장 종결자와 PL/pgSQL 달러 인용을 정확히 사용한다. Flyway SQL에는 psql 메타 명령, 앱 바인딩 변수, 의도하지 않은 `${...}` 치환을 넣지 않는다.
- 로컬 계정·권한은 [초기 구성 절차](../docs/database/local-setup.md)에 따라 `scripts/db/`로 관리한다. `beyond_owner`는 마이그레이션, `beyond_app`은 업무 접근에 사용하며 테이블 변경 시 `grant.sql`과 `verify.sql`을 함께 검토한다.
- 업무 데이터 조작 쿼리는 앱에서 매개변수로 바인딩하고, 마이그레이션은 구조 변경과 필요한 일회성 데이터 변경에 한정한다.
- 격리된 PostgreSQL 17에서 최초 적용, 검증, 재실행 시 추가 적용 0건을 확인한다. 후속 버전은 이전 버전에서의 업그레이드와 기존 데이터 보존도 확인한다.

## JPA와 대화 저장

- `db` 프로필은 Flyway 적용 후 Hibernate `ddl-auto=validate`와 `open-in-view=false`를 유지한다. 스키마 변경 시 엔티티와 `JpaMappingTests`를 함께 확인한다.
- `db` 프로필은 `beyond.member` 인증 세션으로 회원을 식별하고 `ACTIVE` 상태를 재확인한다. 로그인 시 세션 ID·CSRF 토큰을 교체하고 `eraseCredentials()`로 비밀번호 해시를 제거하며, `/api/session/new`는 로그인을 유지한 채 대화만 전환한다.
- Repository는 필요한 메서드만 노출한다. 저장 계층·대화 저장 서비스의 활성 경로 조회, 잠금 순서, 독립 트랜잭션, 무효 요약 정리는 [DB 설계 안내](../docs/database/README.md#저장-계층-사용-기준)를 따르며 추론 호출 흐름에는 트랜잭션을 걸지 않는다.
- API로 전달하는 턴·첨부 식별자는 순차 PK 대신 `OpaqueIdCodec`으로 암복호화한다.
- SSE `done` 이벤트는 저장 완료(`SUCCESS`)를 확인한 뒤에만 전송한다. 실패·연결 해제·시간 초과 시 인터럽트 플래그를 임시 해제해 종료 상태를 기록한 뒤 세션 잠금을 해제한다.

## 빌드·검증

- 서식 검사·적용은 `.\gradlew.bat checkFormat`, `.\gradlew.bat format`, 테스트와 서식 검사는 `.\gradlew.bat check`로 실행한다.
- 저장 서비스·인증·채팅 API·JPA·Repository·권한 변경 시 [격리 DB 검사 절차](../docs/database/README.md#jpa-매핑과-repository-검사)에 따라 임시 PostgreSQL에만 `BTS_TEST_ISOLATED_DB=true`를 설정하고 `.\gradlew.bat test --rerun --tests "beyond.persistence.*" --tests "beyond.chat.DbChat*"`를 실행한 뒤 환경 변수를 해제하고 임시 DB를 폐기한다.
- 운영 JAR 검증 시 `npm.cmd --prefix frontend run build` 후 `.\gradlew.bat bootJar`를 실행한다.
