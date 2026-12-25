# 백엔드·DB 작업 지침

## 구조와 코드 작성

- `src/main/java/beyond/`는 백엔드, `src/test/java/beyond/`는 테스트 코드다. Java 그룹과 루트 패키지 `beyond`를 유지한다. Eclipse Buildship 사용 시 프로젝트 폴더와 `rootProject.name`을 일치시킨다.
- Java와 Gradle은 탭(표시 폭 4칸)을 사용한다. Java 서식은 Spring Java Format을 따르며 줄 너비 기준은 120칸이다.
- 클래스·레코드는 `PascalCase`, 메서드·변수는 `lowerCamelCase`, 상수는 `UPPER_SNAKE_CASE`를 사용한다. 제어문에 중괄호를 사용하고 와일드카드 import를 피한다.
- 필수 의존성은 생성자와 `final` 필드로 주입한다. 단순 주입에는 `@RequiredArgsConstructor`, 단순 요청·응답 데이터에는 `record`를 우선한다.
- HTTP 요청·응답은 컨트롤러, 세션 상태는 `ChatSession`, 공급자 요청과 응답 파싱은 `ModalClient`에 둔다.

## SQL·Flyway

- [DB 설계 안내](../docs/database/README.md), [물리 ERD](../docs/database/erd/chat-physical.md), 실제 마이그레이션을 대조한다. PostgreSQL 17과 프로젝트에서 사용하는 Flyway 버전의 SQL 파싱 호환성을 확인한다.
- 버전별 SQL은 `src/main/resources/db/migration/V<버전>__<설명>.sql`에 UTF-8, LF로 저장한다. 적용된 파일의 내용·이름을 보존하고 실제 적용 상태를 확인한 뒤 새 버전을 추가한다.
- 업무 객체에 `beyond` 스키마를 명시한다. SQL 문장 종결자와 PL/pgSQL 달러 인용을 정확히 사용한다. Flyway SQL에는 psql 메타 명령, 애플리케이션 바인딩 변수, 의도하지 않은 `${...}` 치환을 넣지 않는다.
- 로컬 계정과 권한은 [초기 구성 절차](../docs/database/local-setup.md)에 따라 `scripts/db/`의 psql 스크립트로 관리한다. `beyond_owner`는 마이그레이션, `beyond_app`은 업무 접근에 사용한다. 테이블 변경 시 `grant.sql`과 `verify.sql`을 함께 검토한다.
- 업무 데이터 조작 쿼리는 앱에서 매개변수로 바인딩한다. 마이그레이션은 구조 변경과 필요한 일회성 데이터 변경에 한정한다.
- 격리된 PostgreSQL 17에서 최초 적용, 검증, 재실행 시 추가 적용 0건을 검사한다. 후속 버전은 이전 버전에서의 업그레이드와 기존 데이터 보존도 확인한다. 실제 사용자 DB에는 검증 SQL을 실행하지 않는다.

## JPA와 대화 저장

- 기본 프로필은 DB 없이 실행한다. `db` 프로필은 Flyway 적용 후 Hibernate가 `ddl-auto=validate`로 매핑을 검증한다. Open Session in View는 끈다. 스키마 변경 시 엔티티와 `JpaMappingTests`를 함께 확인한다.
- [저장 계층](../docs/database/README.md#저장-계층-사용-기준)은 필요한 Repository 메서드만 노출한다. 대화 조회는 회원 소유권과 삭제 상태를 확인하고, 턴·첨부·요약은 현재 끝점에서 이어지는 활성 경로를 사용한다.
- [대화 저장 서비스](../docs/database/README.md#대화-저장-서비스)를 API에 연결할 때 회원 ID는 인증 세션에서 얻는다. 화면에는 `transcript`를 사용하고 첨부 본문과 `Attempt`는 서버 내부에 둔다.
- `begin`·`beginRevision`과 `complete`·`fail`은 각각 독립 트랜잭션이다. 추론을 포함한 호출 흐름 전체에 트랜잭션을 걸지 않는다.
- 종료 시 대화(`lockActive`)와 요청(`lockOwnedAttempt`) 순으로 잠근다. 먼저 확정된 상태와 실제 실패 사유를 보존한다. 성공한 답변은 회원 상태, 대화 소유권·삭제 여부, 끝점과 변경 시각을 재확인한 뒤 반영한다.
- 턴·첨부·요청 결과·끝점과 무효 요약 정리를 함께 확정한다. [삭제 정책](../docs/database/standards/deletion.md)에 따라 V1에서는 무효 요약과 그 상위 요약만 물리 삭제한다. 요약 삭제 쿼리는 영속성 컨텍스트를 비우므로 이후 필요한 엔티티를 다시 조회한다.

## 빌드·검증

- 서식 검사 및 적용은 `.\gradlew.bat checkFormat`, `.\gradlew.bat format`을 사용한다.
- 테스트와 서식 검사는 `.\gradlew.bat check`로 실행한다.
- 기본 검사는 DB 통합 테스트를 건너뛴다. 저장 서비스·JPA·Repository·권한 변경 시 [격리 DB 검사 절차](../docs/database/README.md#jpa-매핑과-repository-검사)에 따라 임시 PostgreSQL에만 `BTS_TEST_ISOLATED_DB=true`를 설정하고 `.\gradlew.bat test --rerun --tests "beyond.persistence.*"`를 실행한다. 서비스 테스트는 실제로 커밋하므로 검사 후 환경 변수를 해제하고 임시 DB를 폐기한다.
- 운영 JAR 검증 시 프론트엔드 빌드(`npm.cmd --prefix frontend run build`) 후 `.\gradlew.bat bootJar`를 실행한다.
