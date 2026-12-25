# BeyondThatSea 에이전트 지침

## 프로젝트 개요

BeyondThatSea는 사내 데이터의 외부 반출 통제를 목표로 하는 하이브리드 AI 채팅 서비스다. 현재 기능과 실행 방법은 [README](README.md)와 [기능 문서](docs/features.md)를 참고한다.

| 작업 영역 | 지침 |
| --- | --- |
| 백엔드(Java 25, Spring Boot)·Gradle·Flyway·DB 초기 구성(`scripts/db/`) | [src/AGENTS.md](src/AGENTS.md) |
| 프론트엔드 (React, TypeScript, Vite) | [frontend/AGENTS.md](frontend/AGENTS.md) |
| 추론 및 실행기 (Python, Modal, vLLM) | [inference/AGENTS.md](inference/AGENTS.md) |

해당 영역을 수정할 때 그 영역의 지침을 적용한다. `docs/`에는 기능, 계획, 설계 결정, DB 표준을 기록한다.

## 작업 원칙

- 사용자에게 한국어로 설명한다. 커밋 메시지는 영어 타입과 한국어 제목·본문을 사용한다. 예: `feat: 채팅 응답 스트리밍 추가`
- 작업 전 `git status --short`와 대상 파일의 변경 내용을 확인한다. 기존 변경을 보존하고 요청 범위와 무관한 파일의 수정은 피한다.
- 기존 구현과 테스트를 먼저 확인하고, 현재 코드·설정과 문서를 대조해 작업한다. 기존 API, 세션·CSRF, SSE 계약과 실행기 종료 순서를 변경할 때는 관련 호출부 및 테스트를 함께 검토한다.
- 기능이나 동작 제약이 바뀌면 `docs/features.md`, 과제 상태가 바뀌면 `docs/todo.md`, 기술적 결정이 바뀌면 `docs/adr/`를 갱신한다. 실행 방법 변경은 README에 반영한다.
- 루트 `AGENTS.md`는 사용자가 수정을 명시적으로 요청한 경우에만 변경한다.

## 공통 코드 작성 규칙

- 소스는 UTF-8, LF, 파일 끝 줄바꿈을 사용한다. Windows 배치 파일은 CRLF를 사용한다. `.editorconfig`, `.gitattributes` 및 저장소에 고정된 포매터를 따른다.
- 이름에 역할과 단위를 드러내고 함수마다 한 가지 책임을 둔다. 실패 조건을 먼저 처리하고 필요한 곳에서만 추상화한다.
- 주석은 한국어로 제약과 이유를 설명한다. 예외는 복구하거나 처리할 수 있는 경계에서 잡고, 예외 무시 및 검사 제외 범위는 최소화한다.
- 테스트 이름에 기대 동작을 담고 준비·실행·검증을 구분한다. 버그 수정 시 재현과 회귀 검증을 수행한다.
- 생성물과 잠금 파일은 도구를 사용해 변경한다. 프로젝트 이름 `BeyondThatSea`를 유지한다. 줄 너비는 포매터의 기준이며 긴 URL, 문자열과 테스트 데이터의 내용은 보존한다.

## 보안 및 실행 경계

- 대외비·개인정보·인증 정보는 외부 AI에 전송하거나 로그, 오류 메시지, 문서 및 Git에 남기지 않는다. 외부 추론 검증에는 공개·합성 데이터만 사용한다.
- 로컬 개발 계정과 데이터는 Flyway, 초기 구성 SQL, 테스트 데이터에 복사하지 않는다. DB 통합 검사는 기존 개발 DB와 분리된 임시 PostgreSQL에서 합성 데이터로 실행한다.
- 유료 GPU 실행, 컨테이너 배포 및 외부 업로드는 사용자가 요청한 범위에서만 진행한다. 기본 테스트는 모의 추론 서버를 사용한다.
- GPU 전원 제어는 `frontend/dev/`와 로컬 실행기에 한정한다. 운영 Spring API 및 JAR에는 포함하지 않는다.

## 빌드 및 검증

각 작업 영역의 지침에 있는 빌드·검증 명령을 사용하고 `git diff --check`로 변경 사항을 확인한다. 커밋 전에는 `git diff --cached`와 `git diff --cached --check`로 실제 포함 범위와 서식을 확인한다. 실행한 검사와 미검증 범위를 결과에 명시한다.

## 작업별 참고 문서

현재 작업에 관련된 문서를 참고한다.

| 작업 | 문서 |
| --- | --- |
| 구현된 기능과 제약, 미구현 계획 | [기능](docs/features.md), [TODO](docs/todo.md) |
| 기술 선택과 설계 결정 | [ADR](docs/adr/README.md), [아키텍처](docs/architecture.md) |
| DB 및 마이그레이션 | [DB 설계와 통합 검사](docs/database/README.md), [로컬 초기 구성](docs/database/local-setup.md) |
| 추론, 모델, 벤치마크 | [추론 평가](docs/inference.md) |
| 데이터 보호와 외부 전송 | [DLP 정책 검토](docs/dlp.md) |
| 배포와 무중단 전환 | [배포 설계](docs/deployment.md) |
