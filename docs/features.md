# 구현된 기능

현재 BeyondThatSea 저장소에 구현되어 있는 기능과 동작 제약을 정리합니다. 향후 계획과 미구현 항목은 [TODO](todo.md)를 참고합니다.

## 1. AI 채팅과 세션 관리

- React 채팅 UI에서 Spring Boot를 통해 Modal L4 한 장의 `openai/gpt-oss-20b`(vLLM, OpenAI 호환 `/v1/chat/completions`)와 연속 대화를 주고받습니다.
- 답변은 SSE(Server-Sent Events)로 실시간 스트리밍하며 Markdown으로 렌더링합니다.
- 로그인과 DB 없이 HTTP 세션(`SameSite=Strict`, 쿠키 기반)에 대화를 유지합니다.
- `db` 프로필에서는 기동 시 Flyway가 [채팅 스키마 V1](database/erd/chat-physical.md)을 준비하고 Hibernate가 JPA 매핑을 검증합니다. 이 프로필에서도 현재 채팅은 HTTP 세션에 저장됩니다.
- 완료된 질문과 답변은 새로고침해도 복원되며, 같은 쿠키를 쓰는 탭은 대화를 공유합니다.
- 세션당 한 번에 한 요청만 처리하며, 실패한 요청은 대화 내역에 남기지 않습니다.
- **새 대화 시작**, 세션 만료 또는 서버 종료 시 세션과 대화 내역이 초기화됩니다.
- Spring Security CSRF 보호를 적용하고 로컬 앱 서버는 `127.0.0.1`에만 바인딩합니다.

## 2. 텍스트 파일 첨부

- 클립 버튼으로 UTF-8 텍스트 파일을 여러 개 선택해 질문과 함께 보낼 수 있습니다.
- 지원 확장자: `TXT`, `CSV`, `TSV`, `MD`, `LOG`, `JSON`, `XML`, `YAML`, `YML`, `HTML`, `CSS`, `JS`, `TS`, `PY`, `JAVA`, `SQL`
- 브라우저에서 텍스트로 읽어 JSON으로 전송합니다. 화면 복원 시에는 첨부 파일명만 표시하고, 모델 요청용 대화에는 파일 본문도 함께 포함합니다.
- 질문, 이전 대화, 첨부 파일명과 내용은 검사나 마스킹 없이 외부 Modal로 전송되므로 공개·합성 자료만 사용해야 합니다.

## 3. 대화 내역 자동 요약

- 후속 질문을 보내기 전에 기존 대화 본문(첨부 내용과 이전 요약 포함)을 JTokkit의 `o200k_base`로 계산합니다.
- `8,192`토큰을 초과하면 오래된 `6,144`토큰씩 별도 모델 요청으로 요약해 대화 앞부분에 배치합니다.
- 경계에 걸친 UTF-8 문자는 원문 쪽에 남겨 최근 `2,048`토큰 이상을 원문으로 유지하며, 화면에 표시되는 대화 원문은 그대로 유지합니다.
- 추론 출력 상한은 요약 `1,024`토큰, 답변 `2,048`토큰입니다. 현재 앱에서는 시스템 메시지를 설정하지 않습니다.
- **제약:** 요약에는 추가 추론 시간과 비용이 들며 세부 정보가 누락될 수 있습니다. 새 질문과 새 첨부는 압축하지 않으며, 대화 형식과 답변을 포함해 vLLM의 `16,384`토큰 한도를 넘으면 요청이 실패할 수 있습니다. (확정된 후속 설계는 [ADR-0002](adr/0002-conversation-compaction-strategy.md) 참고)

## 4. Modal vLLM 추론과 GPU 스냅샷

- `inference/app.py`: 공식 vLLM 이미지와 Modal Volume 모델 캐시를 사용하며, [GPU Memory Snapshot](https://modal.com/docs/guide/memory-snapshots)을 적용해 배포된 `beyond-that-sea-gpt-oss` 앱에서 스냅샷을 생성·복원합니다. 유휴 축소 설정은 60초입니다.
- `inference/run.py`: 배포된 Modal 앱 조회, 임시 프록시 토큰 발급 및 Java 환경 변수 전달, 로컬 Spring Boot 기동과 정상 종료 시 임시 토큰 삭제를 수행합니다. `--check` 옵션으로 합성 CSV 첨부·새로고침 복원·후속 질문·새 대화 초기화를 검증한 뒤 자동 종료할 수 있습니다.

## 5. 개발 전용 L4 전원 제어

- `npm.cmd --prefix frontend run dev:gpu` 실행 시 전용 Vite 개발 서버(`localhost:5173` / `127.0.0.1:5173`)에서만 `frontend/dev/main.tsx` 진입점으로 L4 켜기·끄기·기동 취소와 상태 표시를 제공합니다.
- 로컬 실행기가 없을 때는 GPU를 깨우지 않는 Modal 통계 API(`get_current_stats()`)로 상태를 조회합니다(꺼짐 30초, 외부 실행 중·조회 실패 10초 간격). 로컬에서 관리하지 않는 외부 컨테이너가 있으면 중복 기동과 외부 종료를 막습니다.
- 사용 중에는 30초 간격으로 모델 준비 상태를 확인하며, 준비 완료 또는 마지막 채팅 전송 요청 기준 10분 후 자동으로 연결을 끊습니다(기동도 10분 제한).
- **운영 코드 분리:** 운영 진입점은 `frontend/src/main.tsx`이며 일반 `npm run dev`와 배포 빌드에서는 전원 UI를 제공하지 않습니다. Spring에는 제어 API나 Python 실행 코드가 없고, `bootJar` 태스크는 개발 제어 파일이나 전원 API 문자열이 포함되면 빌드를 중단합니다.

## 6. 로컬 PostgreSQL(`pgvector`) 구성

- `docker-compose.yml`은 로컬 개발용 `pgvector/pgvector:pg17` 컨테이너 구동 설정(`127.0.0.1:5432` 바인딩, 영속 볼륨 `postgres_data`, `pg_isready` 헬스체크, 환경 변수 기본값)을 제공합니다.
- [JPA 엔티티](../src/main/java/beyond/persistence)는 업무 테이블 6개의 58개 컬럼을 매핑합니다. Hibernate는 테이블을 변경하지 않으며 필수 매핑 컬럼이 없으면 기동에 실패합니다.
- [Repository](database/README.md#저장-계층-사용-기준)는 회원별 활성 대화 경로와 첨부·요약 조회, 무효 요약과 상위 요약 삭제, 추론 시도별 결과 기록을 지원합니다. 채팅 API에는 아직 연결하지 않았습니다.
