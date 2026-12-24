# 외래 키와 상태값

## 참조 무결성

- 테이블 간 참조에는 물리적 FK를 생성한다. 이름은 [명명 규칙](naming.md)을 따른다.
- 물리 삭제의 기본 동작은 `ON DELETE RESTRICT`다. 자식이 부모와 생명주기를 완전히 공유하고 함께 삭제해도 되는 경우에만 `ON DELETE CASCADE`를 적용한다.
- 요약 삭제 시 복합 FK의 `conversation_id`는 유지한다. `summary.parent_summary_id`와 `inference_request.summary_id`에만 `ON DELETE SET NULL (컬럼명)`을 적용한다.
- [논리 삭제](deletion.md)는 행을 갱신하므로 FK 삭제 규칙이 실행되지 않는다. 부모가 논리 삭제되었을 때 자식의 조회와 복구 범위를 별도로 정한다.
- 참조하는 쪽의 FK 인덱스는 조인과 조회 조건, 부모 삭제 시 참조 확인 비용, 기존 복합 인덱스를 검토해 결정한다.

## 상태값

- 프로그램이 정의하는 고정 상태는 Java Enum과 PostgreSQL `VARCHAR` + `CHECK`로 관리한다. 순번 대신 문자열을 저장하고 Java와 DB의 허용값을 함께 변경한다.
- 운영자가 배포 없이 추가하거나 변경해야 하는 값은 코드 테이블로 관리하고 FK로 참조한다.
- 범용 공통코드 테이블은 여러 업무에서 공유할 요구가 확인되면 도입한다. PostgreSQL 전용 ENUM은 별도 근거가 있을 때만 채택한다.
