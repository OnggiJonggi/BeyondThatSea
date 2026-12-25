# 사내 AI 채팅 물리 ERD · 대화 체이닝

**Flyway V1** · PostgreSQL 17 · `beyond` 스키마 · 6개 테이블, 58개 컬럼 · [V1 마이그레이션](../../../src/main/resources/db/migration/V1__create_chat_schema.sql)

[논리 ERD](chat.md)에서 마지막 질문만 수정한다는 정책을 유지한다. **수정에 성공하면 원본과 같은 이전 턴을 가리키는 새 질답을 저장한다.** 현재 대화는 `conversation.current_turn_id`에서 시작해 `previous_turn_id`를 따라 복원한다. 모델·공급자·턴 토큰 수는 결과에 연결된 `inference_request`에서 읽는다. [대화 저장 서비스](../README.md#대화-저장-서비스)는 V1에서 질답 저장과 수정·삭제에 따른 요약 정리를 처리한다. 요약 생성과 구간 중복 검사는 후속 과제다.

## 1. 테이블과 관계

모든 PK는 `BIGINT GENERATED ALWAYS AS IDENTITY`다. 그림에서 `NULL` 표시가 없는 컬럼은 필수다. 복합 키의 조합과 처리 규칙은 아래에 설명한다. 결과에서 요청으로 가는 관계는 DB가 허용하는 최대 건수를 표시했다. 저장 서비스는 각 결과를 성공 요청 한 건과 함께 확정한다.

```mermaid
erDiagram
    member ||..o{ conversation : "소유"
    conversation ||..o{ chat_turn : "소속"
    conversation o|..o| chat_turn : "현재 끝점"
    chat_turn o|..o{ chat_turn : "직전 대화"
    chat_turn o|..o{ chat_turn : "수정 원본"
    chat_turn ||..o{ attachment : "첨부"
    conversation ||..o{ summary : "요약"
    chat_turn ||..o{ summary : "시작 턴"
    chat_turn ||..o{ summary : "종료 턴"
    summary o|..o{ summary : "상위 요약"
    conversation ||..o{ inference_request : "추론 시도"
    chat_turn o|..o| inference_request : "답변 결과"
    summary o|..o| inference_request : "요약 결과"

    member {
        bigint member_id PK
        varchar(64) login_id UK
        varchar(255) password_hash
        varchar(100) member_name
        varchar(16) member_status "ACTIVE INACTIVE LOCKED"
        timestamptz last_login_at "NULL"
        timestamptz created_at
        timestamptz updated_at
    }
    conversation {
        bigint conversation_id PK
        bigint member_id FK
        bigint current_turn_id FK "NULL"
        varchar(200) title
        timestamptz last_message_at "NULL"
        timestamptz created_at
        timestamptz updated_at
        timestamptz deleted_at "NULL"
    }
    chat_turn {
        bigint chat_turn_id PK
        bigint conversation_id FK
        bigint previous_turn_id FK "NULL"
        bigint revised_from_turn_id FK "NULL"
        text question_content
        text answer_content
        timestamptz created_at
        timestamptz deleted_at "NULL"
    }
    attachment {
        bigint attachment_id PK
        bigint chat_turn_id FK
        varchar(255) file_name
        text file_content
        integer display_order
        timestamptz created_at
        timestamptz deleted_at "NULL"
    }
    summary {
        bigint summary_id PK
        bigint conversation_id FK
        bigint parent_summary_id FK "NULL"
        integer summary_level
        bigint start_turn_id FK
        bigint end_turn_id FK
        text content
        integer token_count "요약 본문"
        timestamptz created_at
    }
    inference_request {
        bigint inference_request_id PK
        bigint conversation_id FK
        bigint chat_turn_id FK, UK "NULL"
        bigint summary_id FK, UK "NULL"
        varchar(32) request_type
        varchar(32) request_status
        varchar(255) model_name
        varchar(32) provider_type
        integer token_count "NULL, 턴 자체"
        integer input_token_count "NULL"
        integer output_token_count "NULL"
        bigint preprocessing_duration_ms "NULL"
        bigint first_content_duration_ms "NULL"
        bigint request_duration_ms "NULL, 성공 시 필수"
        bigint client_first_content_duration_ms "NULL"
        bigint client_total_duration_ms "NULL"
        timestamptz requested_at
        timestamptz completed_at "NULL, 종료 시 필수"
    }
```

## 2. 연속 삭제와 수정 예시

처음에는 1 → 2 → 3 → 4 → 5가 한 대화였다. 5와 4를 차례로 삭제하고 3에서 6, 7로 이어간 뒤 7의 질문을 수정했다. 새 답변 8이 확정되면 현재 경로는 **1 → 2 → 3 → 6 → 8**이다.

```mermaid
flowchart LR
    T1[1] --> T2[2] --> T3[3]
    T3 --> T4["4 삭제"] --> T5["5 삭제"]
    T3 --> T6[6]
    T6 --> T7["7 수정 전"]
    T6 --> T8["8 현재"]
    T8 -. 수정 원본 .-> T7
    style T8 fill:#dcfce7,stroke:#15803d,color:#14532d
    style T4 fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style T5 fill:#fee2e2,stroke:#dc2626,color:#991b1b
```

실선은 대화 진행 방향이다. 각 행은 직전 턴을 저장한다. 점선은 수정 이력을 조회할 때만 따라간다.

| 동작 | 새 턴의 `previous_turn_id` | 새 턴의 `revised_from_turn_id` | `current_turn_id` |
| --- | --- | --- | --- |
| 빈 대화 생성 | 해당 없음 | 해당 없음 | NULL |
| 최초 질문 1 | NULL | NULL | 1 |
| 5와 4 연속 삭제 | 행 추가 없음 | 행 추가 없음 | 3 |
| 6, 7을 차례로 추가 | 각각 3, 6 | 둘 다 NULL | 7 |
| 7을 수정해 8 생성 | 6 | 7 | 8 |
| 8의 재생성 실패 | 행 추가 없음 | 행 추가 없음 | 8 |

- 첫 질문을 수정하면 새 턴의 이전 턴도 NULL이다. 수정 전 턴은 삭제하지 않는다. 수정 원본을 따라 과거 질답을 조회할 수 있다. 이후 턴 조회는 `previous_turn_id`로 검색한다.
- 대화 순서는 이전 턴과의 연결로 결정한다. 별도 순번을 발급하지 않는다. 생성 시각이 같거나 ID가 대화 순서와 달라도 같은 경로를 복원할 수 있다.
- `last_message_at`은 현재 턴의 `created_at`과 맞춘다. 모두 삭제하면 끝점과 시각을 함께 비운다. 제목만 수정하면 `updated_at`만 갱신한다. 질답은 삽입 후 삭제 시각만 변경하므로 턴에 `updated_at`을 두지 않는다.
- 첨부는 턴별로 파일명, 텍스트 본문, 표시 순서를 저장한다. 수정본에는 남겨 둔 첨부를 다시 저장하므로 같은 파일의 중복 저장 비용이 있다. 명시적으로 제거한 첨부는 수정 성공 시 원본 턴에서도 [논리 삭제](../standards/deletion.md)해 이력 조회와 추론에서 제외한다. 다른 턴에 복사된 파일까지 영구 삭제되지는 않는다.

## 3. 활성 경로 조회

인증 세션의 회원 ID로 대화 소유권을 확인한다. 아래 조회는 키만 역추적한 뒤 질답과 성공 요청을 결합한다. 삭제된 조상으로 경로가 끊기면 일부만 반환하지 않도록 루트 도달 여부를 확인한다.

```sql
WITH RECURSIVE path AS (
    SELECT t.chat_turn_id, t.previous_turn_id, 0 AS depth
    FROM beyond.conversation c
    JOIN beyond.chat_turn t
      ON t.conversation_id = c.conversation_id AND t.chat_turn_id = c.current_turn_id
    WHERE c.member_id = :member_id AND c.conversation_id = :conversation_id
      AND c.deleted_at IS NULL AND t.deleted_at IS NULL
    UNION ALL
    SELECT t.chat_turn_id, t.previous_turn_id, p.depth + 1
    FROM path p
    JOIN beyond.chat_turn t ON t.chat_turn_id = p.previous_turn_id
    WHERE t.deleted_at IS NULL
)
SELECT t.chat_turn_id, t.question_content, t.answer_content,
       r.token_count, r.model_name, r.provider_type
FROM path p
JOIN beyond.chat_turn t ON t.chat_turn_id = p.chat_turn_id
LEFT JOIN beyond.inference_request r ON r.chat_turn_id = t.chat_turn_id
WHERE EXISTS (SELECT 1 FROM path WHERE previous_turn_id IS NULL)
ORDER BY p.depth DESC;
```

조회할 때만 현재 턴의 깊이를 0으로 두고 직전 턴으로 올라갈 때마다 1씩 더한다. 깊이가 큰 순으로 읽으면 첫 질답부터 최신 질답까지 이어진다. 끝점이 있는데 결과가 비거나 요청 정보가 누락되면 추론을 중단하고 정합성을 확인한다. 첨부도 위 경로의 미삭제 턴에 대해서만 `display_order` 순으로 읽는다.

## 4. 추론 요청과 토큰 집계

`inference_request`는 모델 호출 시도마다 한 행을 만든다. 실패와 재시도도 별개다. `chat_turn_id`와 `summary_id`는 **성공한 결과**만 가리킨다. 수정 대상은 성공한 새 턴의 `revised_from_turn_id`에서 확인한다. 실패한 수정 시도의 원본 ID는 이 설계에서 별도로 기록하지 않는다.

| 상태·유형 | 결과 FK | `inference_request.token_count` |
| --- | --- | --- |
| `PROCESSING` | 둘 다 NULL, 종료 시각도 NULL | NULL |
| `SUCCESS` + `CHAT` 또는 `REGENERATE` | 새 `chat_turn_id`만 필수 | 해당 질문, 모델에 전달한 첨부, 답변의 합계 |
| `SUCCESS` + `SUMMARY` | 최초 성공 시 `summary_id` 필수, 요약 물리 삭제 후 NULL | NULL. 요약 본문 길이는 `summary.token_count`에 보관 |
| `FAILED`, `CANCELLED`, `TIMEOUT` | 둘 다 NULL | NULL |

- 모델명과 공급자는 모든 시도에 기록한다. 요약의 모델명도 성공 요청에서 조회한다. 현재 공급자 허용값은 `MODAL`이다. 새 공급자를 도입하면 Java Enum과 CHECK를 함께 변경한다.
- `input_token_count`는 이전 대화·요약을 포함한 실제 요청 입력량, `output_token_count`는 모델이 보고한 생성량이다. 수집할 수 없으면 NULL이다. 이 두 수를 합쳐 턴의 `token_count`로 쓰면 과거 대화를 중복 집계하게 된다.
- [요약 기준](../../adr/0002-conversation-compaction-strategy.md)을 계산할 때는 활성 경로에서 아직 요약하지 않은 턴에 연결된 성공 요청의 `token_count`만 더한다. 실패 기록과 분기 이력은 제외한다. 질답이 남아 있는 동안 성공 요청도 보존한다.
- 요청에 질문·답변·첨부 본문을 중복 저장하지 않는다. 첫 전송 시각은 `requested_at`, 성공·실패 등 종료 시각은 `completed_at`이다. 경과 시간은 각 장비에서 단조 시계로 측정한다. 미측정은 NULL, 1ms 미만은 0이다.

| 밀리초 컬럼 | 구간 |
| --- | --- |
| `preprocessing_duration_ms` | Spring의 질문 수신부터 답변용 첫 전송 직전까지. 앞서 동기 요약을 했다면 그 대기도 포함 |
| `first_content_duration_ms` | 첫 전송부터 [ModalClient](../../../src/main/java/beyond/chat/ModalClient.java)가 첫 답변 본문을 읽을 때까지. 내부 reasoning은 제외 |
| `request_duration_ms` | 첫 전송부터 SSE 종료 또는 요청 실패까지. 성공 시 필수. 요약도 별도 요청으로 측정 |
| `client_first_content_duration_ms` | 브라우저에서 전송 동작부터 첫 답변 표시까지 |
| `client_total_duration_ms` | 같은 동작부터 표시 완료까지. 클라이언트 값은 요청 소유권 검증 후 별도로 반영 |

## 5. 저장 순서와 요약 정합성

1. 대화의 소유권·삭제 상태와 현재 끝점을 확인한다. 수정은 끝점에만 허용한다. 수정 전 질답과 이를 포함한 요약을 입력에서 제외한다. 질문이 비었다면 유효한 첨부가 있어야 한다. 추론 중에는 대화 행 잠금을 유지하지 않는다.
2. 추론이 끝나면 짧은 트랜잭션에서 대화 행을 `FOR UPDATE`로 잠근다. 소유권·삭제 상태·끝점을 재확인한다. 대상이 바뀌었으면 오래된 결과를 버리고 요청을 `CANCELLED`로 종료한다. 실패 시 기존 경로와 첨부를 유지한다.
3. 새 턴, 첨부, 성공 요청 연결, 현재 끝점·시각 변경, 무효 요약 물리 삭제를 함께 커밋한다. 성공 요청의 상태·결과 FK·토큰 수·종료 시각·소요 시간을 한 번의 UPDATE로 채운다. 요청 한 건의 결과를 바꾸거나 성공 요청만 따로 삭제하는 작업은 허용하지 않는다.
4. 연속 삭제 시에도 대화 행을 잠그고 현재 끝점부터 지정한 지점까지 실제 경로를 따라 삭제 시각을 기록한다. 남은 끝점과 시각을 함께 갱신한다. 대화 전체 삭제 시에는 대화 행만 논리 삭제한다. 별도 분기의 턴은 함께 지우지 않는다.
5. 요약의 `start_turn_id`와 `end_turn_id`는 양 끝을 포함한다. 종료 턴에서 이전 턴을 따라 시작 턴에 도달해야 한다. 숫자 범위로는 분기를 구분할 수 없어 기존 `btree_gist` 배제 제약을 제거했다.
6. **활성 요약 중복 검사는 저장 서비스가 담당한다.** 같은 대화 잠금 안에서 현재 경로의 턴 ID에 위치를 붙인다. 부모가 없는 요약 중 양 끝이 경로에 있는 것만 사용한다. 시작 위치순으로 정렬해 다음 시작이 직전 종료 이하면 커밋을 거부한다. 상위 요약은 같은 계층의 연속 구간을 묶어 한 단계 높이고 자식 연결까지 마친 최종 상태에서 검사한다.
7. 수정·삭제로 무효화된 구간과 그 상위 요약을 같은 트랜잭션에서 물리 삭제한다. 유효한 하위 요약은 부모 연결만 해제된다. **요약이 상위 요약에 포함됐다는 이유만으로 삭제하지 않는다.** 비동기 요약 저장 직전에 대상 경로, 첨부, 하위 요약을 재검사한다. 뒤에 새 턴만 추가되었으면 기존 구간은 재사용할 수 있다.

### 무효 요약과 상위 요약 삭제

대화 잠금과 소유권 확인 후 저장 서비스가 무효 요약을 지정한다. 아래 바인딩 변수는 애플리케이션 조회·변경용이다. 여러 구간이 무효라면 시작 집합에 모두 포함한다. FK만으로는 무효화된 상위 구간을 판단할 수 없다.

```sql
WITH RECURSIVE invalid_summary AS (
    SELECT summary_id, parent_summary_id FROM beyond.summary
    WHERE conversation_id = :conversation_id AND summary_id = :summary_id
    UNION
    SELECT s.summary_id, s.parent_summary_id
    FROM beyond.summary s
    JOIN invalid_summary i ON s.summary_id = i.parent_summary_id
    WHERE s.conversation_id = :conversation_id
)
DELETE FROM beyond.summary
WHERE conversation_id = :conversation_id
  AND summary_id IN (SELECT summary_id FROM invalid_summary);
```

삭제된 요약 본문은 복구할 수 없다. 생성 요청의 성공 상태·대화 ID·모델·사용량·소요 시간은 남는다. 성공 시점부터 요약 참조가 빠지거나 살아 있는 요약의 참조를 임의로 비우는 행위는 트리거가 거부한다.

## 6. 제약과 인덱스

| 범위 | PostgreSQL이 보장하는 사항 |
| --- | --- |
| 참조 | 기본은 `ON DELETE RESTRICT`. 요약 삭제 시에만 `summary.parent_summary_id`와 `inference_request.summary_id`에 열 지정 `SET NULL`을 적용한다. 끝점, 이전 턴, 수정 원본, 요약 경계·부모, 추론 결과는 `conversation_id`를 포함한 복합 FK로 같은 대화에 한정 |
| 질답 | 삽입 전 트리거가 같은 대화에 이미 존재하는 미삭제 턴만 참조하도록 검사한다. 수정본과 원본의 직전 턴은 같아야 한다. 삽입 후 연결과 본문 변경을 금지해 순환과 덮어쓰기를 막는다. |
| 첨부 | `UNIQUE (chat_turn_id, display_order)`. 양수 순번, 파일명 중복 가능 |
| 요약 | 트리거로 등록 시 시작·종료 턴의 연결 확인. 계층 1 이상, 직접 자기 참조 금지 |
| 요청 | 유형·상태별 결과와 종료 시각 검사. 결과별 UNIQUE로 같은 결과에 성공 요청을 두 번 연결할 수 없다. 역방향으로 모든 결과에 성공 요청이 존재하는지는 저장 서비스에서 보장 |
| 조회 | 회원별 최근 대화, 직전 턴별 자식, 수정본, 상위 요약별 자식, 활성 요약의 종료 턴, 대화별 최근 요청에 별도 인덱스 |

PK 외에는 DB 기본값을 두지 않는다. 시각은 Java `Instant`로 저장하고 한국 시간으로 표시한다. 로그인 ID는 대소문자를 구분하고 앞뒤 공백을 제거한다. [계정 권한](../standards/access.md)에 따라 앱에는 DDL 권한을 주지 않고 업무 테이블 중 `summary`에만 DELETE를 허용한다.

**후속 검증**에는 동시 수정·삭제와 요약 완료의 경합, 보존 기간과 영구 삭제 순서, 합성 데이터 조회 계획, 기존 DB의 [Flyway](../../adr/0005-flyway.md) 전환이 남아 있다. 이 구조는 질답과 수정 원본을 보존한다. 과거의 모든 경로 전환을 시간순으로 기록하는 감사 로그는 포함하지 않는다.
