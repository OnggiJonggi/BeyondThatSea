# DB 표준 용어

같은 의미에는 같은 영문을 사용한다. 아래 항목은 [명명 규칙](../standards/naming.md)에 사용할 기본 어휘다.

| 논리명 | 물리명 | 의미 |
| --- | --- | --- |
| 대화 | `conversation` | 질문과 답변이 이어지는 한 대화 |
| 회원 | `member` | 사내 AI 채팅을 이용하는 계정 |
| 대화 턴 | `chat_turn` | 완료된 사용자 질문과 AI 답변 한 쌍 |
| 현재 턴 | `current_turn_id` | 대화의 활성 경로를 끝내는 턴의 ID |
| 이전 턴 | `previous_turn_id` | 현재 질문이 이어지는 직전 턴의 ID |
| 수정 원본 턴 | `revised_from_turn_id` | 수정하거나 재생성하기 직전 질답의 ID |
| 추론 요청 | `inference_request` | 답변 또는 요약 생성 시도 한 건 |
| 채팅 메시지 | `chat_message` | 대화에서 한 주체가 보낸 개별 메시지 |
| 세션 | `session` | 요청 간 상태를 유지하는 단위. 대화와의 대응 관계는 별도로 결정한다. |
| 요약 | `summary` | 이전 대화의 내용을 압축한 결과 |
| 첨부 파일 | `attachment` | 사용자가 질문에 첨부한 파일 |
| 문서 | `document` | 검색 대상으로 관리하는 자료 |
| 문서 조각 | `document_chunk` | 검색이나 임베딩을 위해 나눈 문서의 일부 |

예를 들어 Java의 `ChatMessage`와 컬렉션 `messages`는 각각 메시지 한 건과 여러 건을 표현한다. DB 용어를 적용하기 위해 기존 코드 이름을 변경할 필요는 없다.
