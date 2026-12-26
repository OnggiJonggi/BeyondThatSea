# Architecture Decision Records (ADR)

이 폴더는 BeyondThatSea의 기술 선택, 설계 방향, 트레이드오프와 결정 근거를 기록한다.

## 작성 원칙

- 파일명은 `NNNN-kebab-case-title.md` 형식으로 순번을 매긴다.
- 상태는 `제안`, `설계 검토`, `확정`, `대체됨`으로 구분한다.
- 제안과 확정 사항, 가정에 따른 계산 예시와 실제 벤치마크 결과를 섞어 쓰지 않는다.
- 비밀값, 대외비 데이터, 개인 정보는 기록하지 않는다.

## 목록

| 번호 | 문서 | 상태 | 요약 |
| --- | --- | --- | --- |
| 0001 | [Java 25 버전 선택](0001-java-25-selection.md) | 확정 | 장시간 AI 추론·SSE 대기 처리를 위한 가상 스레드 핀닝 해소 및 라이브러리 호환성 기준 |
| 0002 | [대화 원문 보관과 비동기 계층형 요약](0002-conversation-compaction-strategy.md) | 확정 | 답변 완료 시 미요약 원문이 8K 이상이면 가장 오래된 약 4K를 턴 단위로 비동기 요약 |
| 0003 | [외부 GPU 서비스 선택 (Modal)](0003-external-gpu-service-selection.md) | 확정 | 간헐적 파일럿 트래픽을 위한 유휴 비용 0원·월 30달러 크레딧 기준 Modal 선택과 규모 확대 시 대안 |
| 0004 | [데이터베이스 선택 (PostgreSQL + pgvector)](0004-database-selection.md) | 확정 | 향후 영속화·사내 문서 검색(RAG) 대응 및 오픈소스 라이선스 기준 PostgreSQL + `pgvector` 채택 |
| 0005 | [Flyway로 DB 변경 이력 관리](0005-flyway.md) | 확정 | 여러 환경에 버전별 SQL을 순서대로 적용하고 Git에서 변경 이력 검토 |
| 0006 | [채팅 화면과 서버의 대화 버전 동기화](0006-chat-version.md) | 확정 | 여러 탭에서 대화가 달라지면 추론 전에 요청 거부 및 화면 동기화 |
