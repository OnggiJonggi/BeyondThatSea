# 2026-12-24 채팅 물리 설계 및 Flyway V1 작업 기록

이 문서는 최초 물리 설계 및 Flyway V1의 검증 기록이다. 구현 기준은 [DB 표준](README.md), [물리 ERD](erd/chat-physical.md), [Flyway ADR](../adr/0005-flyway.md) 및 [V1 SQL](../../src/main/resources/db/migration/V1__create_chat_schema.sql)을 참고한다.

## 기록된 설계

- PostgreSQL 17의 `beyond` 스키마에 회원, 대화, 대화 턴, 텍스트 첨부, 계층형 요약, 추론 요청의 6개 테이블과 58개 컬럼을 구성했다.
- `conversation.current_turn_id`에서 `previous_turn_id`를 역추적해 깊이 역순으로 읽는다. 턴 순번과 수정 시각을 두지 않으며, 마지막 질문 수정 성공 시 새로운 행을 생성하고 `revised_from_turn_id`로 원본과 연결한다. 실패 시 기존 경로를 유지한다.
- `inference_request`에 시도별 모델·공급자, 턴 토큰 수, 실제 입출력 사용량, 서버·브라우저 경과 시간을 기록한다. 첫 답변은 reasoning을 제외한 본문이며 요약 본문 토큰 수는 `summary`에 보관한다.
- 요약 범위는 `start_turn_id`와 `end_turn_id`로 나타낸다. 상위 요약 생성 시 하위 요약을 보존한다. 원문 수정·삭제로 무효화된 요약과 상위 요약만 물리 삭제하며, 복합 FK의 열 지정 SET NULL로 하위 요약 부모 ID와 성공 요청의 요약 ID만 비워 대화 ID 및 비용 분석 이력을 보존한다.
- DB 트리거는 턴 연결 불변, 동일 경로 요약, 최초 요약 성공 시 결과 연결을 검사한다. 서비스에서 대화 행 잠금, 활성 구간 중복 검사, 무효 상위 요약의 재귀 삭제 및 성공 요청 누락 방지를 처리한다.

기본 프로필은 HTTP 세션으로 실행하고 `db` 프로필은 Flyway로 스키마를 준비한다.

## 당시 검증 결과

- 임시 PostgreSQL 17.12: V1 최초 적용, Flyway 12.11.0 validate, 재실행 추가 0건, 상위 요약 삭제 후 하위 요약·요청 이력 보존 확인.
- PGlite 17.5: 재귀 삭제, 삭제·수정 후 활성 경로, 제약 위반 18건 거부, ERD 58개 컬럼 대조 확인.
- Gradle check 14개 테스트, `git diff --check` 통과.
- Docker Compose DB 적용, 역할과 권한, 기존 DB 업그레이드, JPA 영속화, 요청별 계측과 동시성 검증은 후속 작업으로 기록했다.

## 2026-12-25 후속 검증

격리된 Docker Compose PostgreSQL 17에서 [초기 구성](local-setup.md)과 [저장 계층 검사](README.md#jpa-매핑과-repository-검사)를 실행했다. 기존 V1 SQL은 변경하지 않았다.

- 계정과 스키마 초기화를 두 번 실행하고 `vector` 연산을 확인했다. `beyond_owner`로 V1을 적용한 뒤 재기동 시 추가 적용은 0건이었다. `beyond_app`의 업무 접근을 확인하고 테이블 생성, 일반 턴 삭제, Flyway 이력 조회가 거부되는지 검사했다.
- Hibernate가 업무 테이블 6개, 컬럼 58개를 매핑했다. 임시 DB에서 첨부 본문 컬럼명을 바꾸자 시작 시 누락을 감지했다.
- 기본 테스트 14건과 별도 PostgreSQL 통합 테스트 5건이 통과했다. DB 검사는 매핑 대조 1건과 Repository 검사 4건이다. 회원별 활성 대화와 첨부 조회, 끊긴 경로 제외, 무효 요약 삭제 후 하위 요약과 요청 이력 보존, 실패와 재시도 구분을 확인했다.

채팅 API는 두 프로필 모두 HTTP 세션을 사용한다. 다음 작업은 저장 서비스에서 대화 잠금, 끝점 재확인, 추론 결과와 요약 변경을 한 트랜잭션으로 처리하고 동시 요청을 검증하는 것이다. 기존 DB 전환도 별도 검증이 필요하다.
