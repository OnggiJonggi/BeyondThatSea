# ADR 0005. Flyway로 DB 변경 이력 관리

- 상태 | 확정 (구현 예정)
- 결정일 | 2026-12-23

## 배경과 결정

여러 개발 PC에서 코드를 동기화해도 각 PostgreSQL의 스키마는 자동으로 바뀌지 않는다. DB마다 수동으로 실행한 SQL을 추적하는 부담을 줄이기 위해 Flyway를 채택한다. 변경 SQL을 Git에서 검토하고 Flyway가 각 DB의 적용 이력을 기준으로 누락된 버전을 순서대로 실행하도록 한다.

## 대안과 비용

수동 실행은 별도 도구가 필요 없지만 적용 순서와 누락을 사람이 확인해야 한다. Hibernate의 자동 갱신은 초기 개발이 간단하지만 데이터 변환과 pgvector 인덱스까지 포함한 변경 순서를 코드 리뷰하기 어렵다. Flyway를 쓰면 변경마다 버전과 SQL을 관리해야 한다. 이미 적용한 버전은 체크섬 검증을 위해 그대로 두고 후속 버전으로 수정한다. Git에서 파일을 되돌려도 적용된 DDL과 삭제된 데이터가 복원되지는 않는다.

## 적용 계획

- 물리 ERD가 정해지면 최초 DDL부터 버전별 SQL을 작성한다. Spring Boot 기본 경로인 `src/main/resources/db/migration/`과 `V1__create_conversation.sql` 형태의 파일명을 우선 검토한다.
- [계정 권한](../database/standards/access.md)에 따라 스키마 변경 권한과 앱 실행 권한을 분리한다. 개발 시 기동 단계 실행, 운영 시 별도 배포 단계 실행과 JPA 매핑 검증은 구현 시 결정한다.
- 빈 DB의 최초 구성, 기존 버전에서의 업그레이드, 재실행 시 중복 적용 여부를 검증한다. 백업과 복구 절차는 별도로 마련한다.

참고 문서는 [Flyway 버전별 마이그레이션](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/versioned-migrations)과 [Spring Boot 초기화 가이드](https://docs.spring.io/spring-boot/how-to/data-initialization.html)다.
