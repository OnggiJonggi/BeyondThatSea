# DB 설계 안내

DB 설계와 SQL 작성 전 [명명 규칙](standards/naming.md), [표준 용어](dictionary/terms.md), [허용 약어](dictionary/abbreviations.md)를 확인한다. 새 용어나 약어가 필요하면 기존 항목과 의미가 겹치는지 검토하고 같은 변경에서 사전을 갱신한다.

[로컬 DB 초기 구성과 권한 검사](local-setup.md)에서 Docker PostgreSQL의 계정 설정, Flyway 실행, V1 권한 검증 순서를 확인한다.

## JPA 매핑과 Repository 검사

기본 `gradlew.bat check`는 DB 없이 실행하며 JPA 통합 검사는 건너뛴다. 별도 PowerShell 창에서 **폐기 가능한 PostgreSQL 17 테스트 DB**에만 [계정 및 접속 환경 변수](local-setup.md)를 설정한다. 아래 검사는 `db` 프로필로 기동하므로 미적용 Flyway 마이그레이션을 실행할 수 있다. 개발 중인 실제 DB의 접속 정보는 사용하지 않는다.

전체 검사 전에는 테스트 DB에 [업무 권한 부여](local-setup.md#3-flyway-실행과-업무-권한-부여)까지 완료한다. 권한 부여 전에는 `--tests beyond.persistence.JpaMappingTests`로 매핑만 검사할 수 있다.

```powershell
$env:BTS_TEST_ISOLATED_DB = 'true'
try {
    .\gradlew.bat test --rerun --tests "beyond.persistence.*" --tests "beyond.chat.DbChat*"
} finally {
    Remove-Item Env:BTS_TEST_ISOLATED_DB
}
```

Hibernate의 기동 검증과 별도로 V1의 업무 테이블 및 컬럼 목록을 엔티티 매핑과 양방향으로 대조한다. 신규 마이그레이션을 작성할 때는 예상 테이블과 컬럼 수도 함께 검토한다.

[Repository 검사](../../src/test/java/beyond/persistence/RepositoryTests.java)는 합성 데이터를 저장하고 영속성 컨텍스트를 비운 뒤 DB에서 다시 읽는다. 테스트별 트랜잭션을 롤백해도 IDENTITY 시퀀스는 증가한다.

### 저장 계층 사용 기준

- 로그인 기록은 활성 회원에 한해 `last_login_at`과 `updated_at`만 갱신한다. 갱신된 행이 없으면 인증 세션을 발급하지 않는다.
- 대화 조회에는 인증된 회원 ID와 대화 ID를 함께 전달한다. 턴, 첨부, 최상위 요약은 [활성 경로](erd/chat-physical.md#3-활성-경로-조회)에 한정한다. 삭제된 조상으로 경로가 끊기면 결과가 비므로 대화 끝점이 있는 경우 저장 서비스가 정합성을 확인해야 한다.
- 변경 트랜잭션에서 `lockActive`로 대화를 먼저 잠근다. 관리 상태의 엔티티 변경은 JPA가 반영한다. 일반 테이블에는 물리 삭제 메서드를 제공하지 않는다.
- 무효 요약을 정하는 책임은 저장 서비스에 있다. 마지막 질문 수정과 연속 삭제에는 `deleteEndingAtWithAncestors`를 사용한다. 변경 구간이 항상 끝점을 포함하므로 이 구간에 걸친 활성 요약은 그 안에서 끝난다. 지정한 요약을 삭제하는 `deleteWithAncestors`와 마찬가지로 상위 요약까지 삭제하고 FK 변경을 반영하기 위해 영속성 컨텍스트 전체를 비운다. 다른 변경을 마친 뒤 호출하거나 이후 필요한 엔티티를 다시 읽는다.

### 대화 저장 서비스

[`ConversationService`](../../src/main/java/beyond/persistence/ConversationService.java)는 `db` 프로필 전용이다. [통합 테스트](../../src/test/java/beyond/persistence/ConversationServiceTests.java)는 위 격리 DB 검사에 포함된다. 요청 간 경합과 롤백을 검증하기 위해 별도 트랜잭션에서 합성 데이터를 실제로 커밋한다. 검사 후 임시 DB를 폐기한다.

1. 인증 세션에서 얻은 회원 ID로 대화를 생성하거나 조회한다. 화면용 `transcript`는 첨부 ID와 파일명만 읽는다. 모델용 이력은 첨부 본문을 포함하므로 브라우저에 전달하거나 로그로 남기지 않는다.
2. `begin`과 `beginRevision`은 대화를 잠근 뒤 화면에서 본 끝점과 현재 끝점이 일치할 때만 추론 시도를 등록한다. 빈 대화의 예상 끝점은 `null`이다. 반환된 `Attempt`는 서버 내부에서만 유지한다. 수정 시 `history()`는 마지막 질답을 제외하고 `question()`은 남겨 둔 첨부 다음에 새 첨부를 담는다. 시도 등록과 종료 메서드는 각각 독립적으로 커밋하므로 호출부에서 외부 트랜잭션이나 대화 잠금을 유지하지 않는다.
3. 추론은 트랜잭션 밖에서 수행한다. 성공 시 `complete`에 답변, 이번 질문·첨부·답변만의 토큰 수, 단조 시계로 측정한 소요 시간(ms)을 전달한다. 실패·취소·시간 초과에는 `fail`을 호출한다. 두 메서드 모두 최종 요청 상태를 반환하며 먼저 확정된 결과를 덮어쓰지 않는다.
4. 완료 시 대화와 요청을 순서대로 잠근다. 성공한 답변은 회원이 비활성화되거나 대화가 삭제된 경우, 끝점 또는 변경 시각이 달라진 경우에 `CANCELLED`로 처리한다. 명시적인 실패와 시간 초과는 실제 종료 사유를 유지한다. 시스템 시계가 역행해도 요청 종료 시각은 시작 시각보다 앞서지 않는다. 질답·첨부·성공 요청·끝점·무효 요약 정리는 함께 확정한다.
5. `deleteFrom`은 예상 끝점부터 지정한 턴까지 활성 경로를 따라 논리 삭제한다. `deleteConversation`은 대화 자체만 논리 삭제한다. 비동기 계층형 요약 생성은 [후속 과제](../todo.md)다.

## 확정 범위

- 사용자 질문과 AI 답변은 DB에 전문을 보관한다. 추론용 요약을 생성해도 원문을 대체하거나 삭제하지 않는다. 원문을 다시 조회하고 요약을 재생성할 수 있도록 한다.
- [계층형 요약](../adr/0002-conversation-compaction-strategy.md)을 채택한다. 각 요약이 포괄하는 원문 구간과 하위 요약의 관계를 설계에 반영한다.

[체이닝 물리 ERD](erd/chat-physical.md)와 [Flyway V1](../../src/main/resources/db/migration/V1__create_chat_schema.sql)이 현재 스키마 기준이다. 최초 마이그레이션의 [설계·검증 기록](flyway-v1-validation.md)을 참고한다. 기본 모드는 HTTP 세션에 대화를 저장하고 `db` 모드는 PostgreSQL에 저장한다.

- 시간은 Java에서 관리하고 한국 시간대를 기준으로 한다. 논리 삭제가 기본이며, 서버에 저장된 비텍스트 바이너리 첨부 파일을 명시적으로 제거하는 경우 [물리 삭제를 우선한다](standards/deletion.md).
- 대화마다 마지막 사용자 질문 한 건만 수정하도록 한다. 첨부 텍스트는 질문과 분리하고 논리 삭제한다. 수정 시 마지막 답변만 재생성한다.
- 물리적 FK와 기본 RESTRICT를 사용한다. 고정 상태는 Java Enum과 VARCHAR + CHECK로, 운영자가 변경하는 값은 코드 테이블로 관리한다. 전용 스키마 `beyond`의 소유자와 앱 계정을 분리한다.

- [데이터 타입과 시간대](standards/data-types.md), [공통 컬럼](standards/common-columns.md), [삭제 정책](standards/deletion.md)을 따른다. 각 문서의 검토안은 확정 전까지 일괄 적용하지 않는다.
- [외래 키와 상태값](standards/constraints.md)은 Flyway로 적용하고 [스키마와 계정 권한](standards/access.md)은 초기 구성 스크립트로 관리한다.
- [PostgreSQL 17과 pgvector 선정 근거](../adr/0004-database-selection.md)는 ADR에서 관리한다. 설계 대안과 선택 근거는 [ADR 목록](../adr/README.md)에 연결하고 적용할 규칙은 이 폴더에서 관리한다.
- 물리명은 소문자 snake_case, 테이블명은 단수형으로 통일한다. 단수형은 프로젝트 선택이다. 한 행의 의미를 표현하고 복수형 변환 없이 PK와 FK 이름을 맞출 수 있다.
- [사내 AI 채팅 ERD v2](erd/chat.md)의 다섯 테이블은 BIGINT IDENTITY를 사용한다. [다중 로그인과 여러 WAS 운영](../someday.md)을 검토할 때 DB 동시성 제어를 다시 논의한다.

## 다음 설계 순서

1. 원문·첨부·추론 요청 보존 기간과 영구 삭제 시점을 정한다. 무효 요약은 [물리 삭제](standards/deletion.md)하고 유효한 하위 요약은 재사용한다.
2. [Flyway](../adr/0005-flyway.md) 변경은 `src/main/resources/db/migration/`에 후속 버전으로 추가한다. V1에는 논리 v2의 다섯 테이블과 추론 요청이 포함된다.

설계가 진행되면 `standards/`에 NULL·기본값과 인덱스 규칙을 추가한다. 단계별 ERD는 `erd/`, 테이블 정의서는 `tables/`에서 관리한다. 실제 데이터와 접속 비밀값은 기록하지 않는다.
