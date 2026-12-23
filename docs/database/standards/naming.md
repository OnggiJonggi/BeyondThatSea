# PostgreSQL 명명 규칙

## 공통 원칙

- 논리명은 한글, 물리명은 영문 소문자와 숫자를 사용한 `snake_case`로 쓴다. 영문자로 시작하고 단어 사이는 밑줄 하나로 구분한다.
- 큰따옴표가 필요한 이름과 [PostgreSQL 17 예약어](https://www.postgresql.org/docs/17/sql-keywords-appendix.html)는 사용하지 않는다. SQL 키워드는 대문자로 쓴다.
- 제약조건과 인덱스를 포함해 식별자 하나당 [기본 한도 63바이트](https://www.postgresql.org/docs/17/sql-syntax-lexical.html)를 지킨다. 초과하면 중복 표현을 줄이고 [허용 약어](../dictionary/abbreviations.md)를 사용해 이름 충돌을 확인한다. 자동 잘림에 의존하지 않는다.
- [표준 용어](../dictionary/terms.md)를 사용한다. 테이블은 행 하나를 나타내는 단수형 명사로 짓고 `tb_`, `tbl_`은 붙이지 않는다.
- 단수형 규칙은 테이블에 적용한다. 문서 폴더 `docs/`, 컬렉션 변수 `messages`, API 경로 등은 각 영역의 관례를 유지한다.

## 컬럼

| 의미 | 규칙 | 예시 |
| --- | --- | --- |
| 단일 대리 PK | `{table}_id` | `conversation_id` |
| FK | 참조하는 PK 이름을 유지한다. 역할을 구분할 때는 역할명을 쓴다. | `conversation_id`, `sender_id`, `receiver_id` |
| 참·거짓 | `is_`, `has_`, `can_` | `is_active`, `has_attachment`, `can_edit` |
| 일시, 날짜 | `_at`, `_date` | `created_at`, `birth_date` |
| 코드, 유형, 상태 | `_code`, `_type`, `_status` | `status_code`, `message_type`, `processing_status` |
| 이름, 설명 | `_name`, `_description` | `file_name`, `role_description` |
| 개수, 순서, 버전 | `_count`, `_order`, `_version` | `token_count`, `display_order`, `model_version` |
| 크기, 소요 시간 | 단위 명시 | `file_size_bytes`, `duration_ms` |
| 경로, URL | `_path`, `_url` | `storage_path`, `source_url` |

복합 키는 구성 컬럼의 의미를 유지한다. 이름 규칙만으로 별도 ID 컬럼을 추가하지 않는다.

## 제약조건과 기타 객체

| 객체 | 이름 형식 | 예시 |
| --- | --- | --- |
| 기본 키 | `{table}_pkey` | `conversation_pkey` |
| 외래 키 | `{table}_{columns}_fkey` | `chat_message_conversation_id_fkey` |
| 고유 제약 | `{table}_{columns}_key` | `member_email_key` |
| 검사 제약 | `{table}_{condition}_check` | `chat_message_token_count_check` |
| 인덱스 | `{table}_{columns}_idx` | `conversation_created_at_idx` |
| 시퀀스 | `{table}_{column}_seq` | `conversation_conversation_id_seq` |
| 뷰 | `{purpose}_view` | `conversation_summary_view` |
| 트리거 | `{table}_{action}_trg` | `conversation_set_updated_at_trg` |

복합 객체는 정의한 컬럼 순서대로 이름을 밑줄로 연결한다. 예를 들어 `(conversation_id, created_at)` 인덱스는 `chat_message_conversation_id_created_at_idx`로 쓴다.
