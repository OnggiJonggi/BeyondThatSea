# 사내 AI 채팅 논리 ERD

**확정** · PostgreSQL 17 · `beyond` 스키마

회원 한 명이 여러 대화를 소유한다. 대화마다 완료된 질문과 답변을 한 턴으로 저장한다. 앱은 아직 [HTTP 세션](../../features.md)을 사용한다.

> [후속 체이닝 물리 ERD](chat-physical.md)에서는 턴 순번을 없애고 이전 턴 연결로 순서를 복원한다. 수정 이력을 새 턴으로 보존하고, 턴의 모델·공급자·토큰 수를 추론 요청으로 옮기며, 요약 범위를 턴 ID로 지정한다.

```mermaid
erDiagram
    member ||--o{ conversation : "소유"
    conversation ||--o{ chat_turn : "포함"
    chat_turn ||--o{ attachment : "첨부"
    conversation ||--o{ summary : "요약"
    summary o|--o{ summary : "하위 요약 포함"
    chat_turn ||--o{ summary : "시작 턴"
    chat_turn ||--o{ summary : "종료 턴"

    member {
        bigint member_id PK
        varchar login_id UK
        varchar password_hash
        varchar member_name
        varchar member_status
        timestamptz last_login_at
        timestamptz created_at
        timestamptz updated_at
    }

    conversation {
        bigint conversation_id PK
        bigint member_id FK
        varchar title
        timestamptz last_message_at
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    chat_turn {
        bigint chat_turn_id PK
        bigint conversation_id FK
        integer turn_order
        text question_content
        text answer_content
        varchar model_name
        varchar provider_type
        integer token_count
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at
    }

    attachment {
        bigint attachment_id PK
        bigint chat_turn_id FK
        varchar file_name
        text file_content
        integer display_order
        timestamptz created_at
        timestamptz deleted_at
    }

    summary {
        bigint summary_id PK
        bigint conversation_id FK
        bigint parent_summary_id FK
        integer summary_level
        integer start_turn_order FK
        integer end_turn_order FK
        text content
        integer token_count
        varchar model_name
        timestamptz created_at
        timestamptz deleted_at
    }
```

각 자식은 부모 한 건에 속한다. 요약의 상위 요약만 선택 관계다. 모든 PK는 `BIGINT IDENTITY`이며 [물리 FK와 기본 RESTRICT](../standards/constraints.md)를 적용한다.

## 필수 여부와 제약

모든 테이블에서 아래 선택 컬럼 외에는 값이 필수다. [공통 시각](../standards/common-columns.md)은 Java에서 관리한다.

| 테이블 | NULL 허용 | 규칙 |
| --- | --- | --- |
| 회원 `member` | `last_login_at` | 사내 로그인 ID는 유일하다. 계정 상태는 ACTIVE, INACTIVE, LOCKED로 관리한다. 이메일과 탈퇴 시각은 두지 않는다. |
| 대화 `conversation` | `last_message_at`, `deleted_at` | 제목 수정은 마지막 대화 시각을 바꾸지 않는다. |
| 대화 턴 `chat_turn` | `deleted_at` | 대화별 양수인 턴 순서는 유일하며 삭제 후 재사용하지 않는다. 첨부가 있으면 질문에 빈 문자열을 허용한다. |
| 첨부 파일 `attachment` | `deleted_at` | 턴별 양수인 표시 순서는 유일하다. 이름이 같은 파일도 개별 식별한다. |
| 요약 `summary` | `parent_summary_id`, `deleted_at` | 계층은 1부터 시작한다. 시작 턴 순서는 종료 턴 순서 이하이다. |

## 저장과 접근

- 회원은 인증 세션에서 식별하고 대화와 모든 하위 데이터에 소유권을 검사한다. UUID 컬럼은 두지 않는다. API에 순차 PK를 전달해야 하면 서버에서 암복호화한다. 주소창처럼 사용자가 보는 고정 식별자가 필요할 때만 UUID를 검토한다.
- 질문과 답변은 저장·수정·요약 단위가 같아 한 행으로 관리한다. 스트리밍 완료 후 턴과 첨부를 함께 저장한다. 실패한 신규 요청은 저장하지 않는다. 모델명과 공급자는 해당 답변을 기준으로 기록한다.
- 질문·답변·요약·첨부 본문은 글자 수 상한이 정해지지 않아 TEXT로 저장한다. 모델 입력 한도는 토큰으로 별도 검사한다. 턴의 토큰 수는 해당 질문과 모델에 전달한 첨부, 답변만 합산한다. 요약은 요약 본문만 센다. 두 값 모두 음수를 허용하지 않는다.
- 브라우저에서 읽은 파일명과 텍스트를 질문과 분리한다. 화면 복원에는 파일명만 사용하고 모델 요청 시 본문을 결합한다. 원본 바이너리는 저장하지 않는다. [논리 삭제](../standards/deletion.md)한 첨부와 삭제된 부모의 하위 데이터는 조회와 추론에서 제외한다.
- 마지막 질문 수정 시 이전 턴과 유효한 요약을 재사용한다. 기존 마지막 질문과 답변을 입력에서 빼고 수정된 질문에 대한 답변 한 건만 다시 생성한다. 저장 전 마지막 턴 여부를 재검사하고 토큰 수를 갱신한다.

## 계층형 요약

[ADR-0002](../../adr/0002-conversation-compaction-strategy.md)에 따라 원문과 하위 요약을 보존한다.

- 시작과 종료는 양 끝을 포함한다. `(conversation_id, start_turn_order)`와 `(conversation_id, end_turn_order)`가 각각 `chat_turn(conversation_id, turn_order)`를 참조한다.
- `(conversation_id, parent_summary_id)`는 같은 대화의 `summary(conversation_id, summary_id)`를 참조한다. 참조 대상 조합에 UNIQUE를 둔다.
- 상위 요약은 같은 계층의 연속된 하위 구간을 묶고 계층을 하나 높인다. 생성과 부모 연결을 함께 확정한다. 삭제되지 않고 부모가 없는 요약만 활성화한다. 활성 구간은 서로 겹치지 않으며 미요약 원문과 시간순으로 조합한다.
- 원문이나 첨부 변경 시 해당 구간과 상위 요약을 무효화하고 유효한 하위 요약의 부모 연결을 해제한다. 작업 도중 대상이 변경되면 그 결과를 버린다.

보존 기간과 영구 삭제 시점, 답변 재생성 실패 시 처리, 물리 제약과 인덱스는 [후속 과제](../../todo.md)로 남긴다.
