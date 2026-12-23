# 데이터 타입과 시간대

## 확정 기준

업무 날짜의 경계와 일시 표시는 한국 시간대(`Asia/Seoul`)를 기준으로 한다. 생성·수정·삭제 시각은 [Java에서 관리한다](common-columns.md).

## 타입 검토안

| 데이터 | 후보와 선택 기준 |
| --- | --- |
| 시점과 날짜 | 발생 시점은 PostgreSQL `TIMESTAMPTZ`와 Java `Instant`로 표현하고 한국 시간대로 변환한다. 날짜만 의미가 있으면 `DATE`를 쓴다. |
| 문자열 | 업무상 최대 길이가 있으면 `VARCHAR(n)`, 그 외에는 `TEXT`를 검토한다. |
| 수치 | 일반 정수는 `INTEGER`, 큰 누적값은 `BIGINT`, 정확한 비용 계산은 `NUMERIC(p,s)`를 검토한다. |
| 참·거짓 | 두 상태만 있으면 `BOOLEAN NOT NULL`을 검토한다. |
| 가변 구조 | 일반 컬럼으로 표현하기 어려운 가변 메타데이터에 한해 `JSONB`를 검토한다. |

[ERD v2](../erd/chat-v2.md)의 PK는 BIGINT IDENTITY로 통일한다.
