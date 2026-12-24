# DB 설계 안내

DB 설계와 SQL 작성 전 [명명 규칙](standards/naming.md), [표준 용어](dictionary/terms.md), [허용 약어](dictionary/abbreviations.md)를 확인한다. 새 용어나 약어가 필요하면 기존 항목과 의미가 겹치는지 검토하고 같은 변경에서 사전을 갱신한다.

## 확정 범위

- 사용자 질문과 AI 답변은 DB에 전문을 보관한다. 추론용 요약을 생성해도 원문을 대체하거나 삭제하지 않는다. 원문을 다시 조회하고 요약을 재생성할 수 있도록 한다.
- [계층형 요약](../adr/0002-conversation-compaction-strategy.md)을 채택한다. 각 요약이 포괄하는 원문 구간과 하위 요약의 관계를 설계에 반영한다.

[체이닝 물리 ERD](erd/chat-physical.md)와 [Flyway V1](../../src/main/resources/db/migration/V1__create_chat_schema.sql)이 현재 스키마 기준이다. 앱의 대화 저장은 아직 HTTP 세션을 사용한다.

- 시간은 Java에서 관리하고 한국 시간대를 기준으로 한다. 논리 삭제가 기본이며, 서버에 저장된 비텍스트 바이너리 첨부 파일을 명시적으로 제거하는 경우 [물리 삭제를 우선한다](standards/deletion.md).
- 대화마다 마지막 사용자 질문 한 건만 수정하도록 한다. 첨부 텍스트는 질문과 분리하고 논리 삭제한다. 수정 시 마지막 답변만 재생성한다.
- 물리적 FK와 기본 RESTRICT를 사용한다. 고정 상태는 Java Enum과 VARCHAR + CHECK로, 운영자가 변경하는 값은 코드 테이블로 관리한다. 전용 스키마 `beyond`의 소유자와 앱 계정을 분리한다.

- [데이터 타입과 시간대](standards/data-types.md), [공통 컬럼](standards/common-columns.md), [삭제 정책](standards/deletion.md)을 따른다. 각 문서의 검토안은 확정 전까지 일괄 적용하지 않는다.
- [외래 키와 상태값](standards/constraints.md), [스키마와 계정 권한](standards/access.md)은 확정된 설계 기준이다. 실제 DB 적용은 별도 작업이다.
- [PostgreSQL 17과 pgvector 선정 근거](../adr/0004-database-selection.md)는 ADR에서 관리한다. 설계 대안과 선택 근거는 [ADR 목록](../adr/README.md)에 연결하고 적용할 규칙은 이 폴더에서 관리한다.
- 물리명은 소문자 snake_case, 테이블명은 단수형으로 통일한다. 단수형은 프로젝트 선택이다. 한 행의 의미를 표현하고 복수형 변환 없이 PK와 FK 이름을 맞출 수 있다.
- [사내 AI 채팅 ERD v2](erd/chat.md)의 다섯 테이블은 BIGINT IDENTITY를 사용한다. [다중 로그인과 여러 WAS 운영](../someday.md)을 검토할 때 DB 동시성 제어를 다시 논의한다.

## 다음 설계 순서

1. 원문·첨부·추론 요청 보존 기간과 영구 삭제 시점을 정한다. 무효 요약은 [물리 삭제](standards/deletion.md)하고 유효한 하위 요약은 재사용한다.
2. [Flyway](../adr/0005-flyway.md) 변경은 `src/main/resources/db/migration/`에 후속 버전으로 추가한다. V1에는 논리 v2의 다섯 테이블과 추론 요청이 포함된다.

설계가 진행되면 `standards/`에 NULL·기본값과 인덱스 규칙을 추가한다. 단계별 ERD는 `erd/`, 테이블 정의서는 `tables/`에서 관리한다. 실제 데이터와 접속 비밀값은 기록하지 않는다.
