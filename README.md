# BeyondThatSea

React 채팅 화면에서 Spring Boot를 통해 Modal L4 한 장의 `openai/gpt-oss-20b`와 대화하는 로컬 앱입니다. 로그인과 DB 없이 HTTP 세션에 대화를 유지하고 답변은 SSE로 스트리밍합니다.

**질문, 이전 대화, 첨부 파일명과 내용이 검사나 마스킹 없이 외부 Modal로 전송됩니다.** 공개·합성 자료로만 사용하세요.

## 문서 안내

- [구현된 기능](docs/features.md): 연속 대화, 텍스트 파일 첨부, 대화 자동 요약, 개발용 L4 전원 제어 등 현재 기능과 제약
- [TODO 및 향후 계획](docs/todo.md): 단기 과제, 로컬 Ollama·외부 Modal 하이브리드 라우팅, DLP, DB/캐시 확장 계획
- [설계 결정 및 트레이드오프 (ADR)](docs/adr/README.md): Java 25 선정, 대화 압축 전략 등 주요 기술 결정 근거
- [DB 설계 안내](docs/database/README.md)에서 PostgreSQL 명명 규칙과 용어 사전을 확인할 수 있습니다.
- [언젠가 시도할 수도 있는 항목](docs/someday.md)은 일정과 구현 여부가 정해지지 않은 아이디어입니다.
- [공통 에이전트 지침](AGENTS.md), [백엔드](src/AGENTS.md), [프론트엔드](frontend/AGENTS.md), [추론](inference/AGENTS.md) 지침에서 작업 기준과 서식 검사 명령을 확인할 수 있습니다.

## 시작과 종료 (Windows PowerShell)

프로젝트 루트에서 실행합니다. JDK 25, Node.js와 npm, Python, Modal 계정이 필요합니다. 이미 인증한 계정은 `modal setup`을 건너뜁니다.

```powershell
python -m pip install -r inference/requirements.txt
python -m modal setup
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
.\gradlew.bat test bootJar
```

### Modal GPU 스냅샷 배포

[GPU Memory Snapshot](https://modal.com/docs/guide/memory-snapshots)은 배포된 앱에서만 생성됩니다. 최초 사용 전과 `inference/app.py` 변경 후에 배포합니다. 다른 환경을 쓰면 배포와 실행 전에 같은 `$env:MODAL_ENVIRONMENT`를 지정합니다.

```powershell
python -m modal deploy inference/app.py
```

두 실행기는 같은 환경의 `beyond-that-sea-gpt-oss` 앱을 공유하므로 한 번에 하나만 실행합니다.

### 개발 화면에서 L4 켜기와 끄기

5173과 8080 포트를 비운 뒤 프로젝트 루트에서 실행합니다. 이 모드에서는 `inference/run.py`나 STS 서버를 함께 실행하지 않습니다.

```powershell
npm.cmd --prefix frontend run dev:gpu
```

1. [localhost:5173](http://localhost:5173) 또는 [127.0.0.1:5173](http://127.0.0.1:5173)을 엽니다. 두 주소는 L4 전원을 공유하지만 브라우저 세션은 별개입니다.
2. **L4 켜기**에서 비용 안내를 확인하고 **실행하기**를 누릅니다. 상태가 **사용 중**이 되면 질문을 보낼 수 있으며 기동 중 **시작 취소**가 가능합니다.
3. 사용 후 **L4 끄기**를 누릅니다. 진행 중인 답변과 로컬 Spring 서버가 함께 종료됩니다.
4. **종료 미확인**이면 중복 실행하지 말고 터미널의 앱 ID를 확인해 아래 비상 종료 절차를 따릅니다. 개발 서버 종료는 Ctrl+C를 누릅니다.

**비용 주의** — 모든 탭이 같은 전원과 남은 시간을 공유하며 탭을 닫아도 즉시 종료되지 않습니다. 준비 완료 또는 마지막 채팅 요청으로부터 10분 후 자동 종료되며 기동도 10분으로 제한됩니다. GPU는 진행 중인 처리와 유휴 시간(60초)이 끝나야 해제되며 그때까지 [Modal 요금](https://modal.com/pricing)이 과금될 수 있습니다.

### 기존 방식으로 켜기와 끄기 (질문 시 자동 할당)

```powershell
python -X utf8 inference/run.py
```

터미널에 `Open`이 표시되면 [채팅 화면](http://127.0.0.1:8080)을 엽니다. 코드가 바뀌면 프론트엔드 빌드와 `bootJar`를 다시 실행합니다.

- 기본 환경은 `main`이며 필요 시 `$env:MODAL_ENVIRONMENT`로 지정합니다. 임시 프록시 토큰을 발급해 Java 환경 변수로 전달하고 정상 종료 시 삭제합니다.
- 터미널에서 **Ctrl+C**를 한 번 누르고 정리 완료까지 기다립니다. 브라우저 탭만 닫으면 실행기는 유지됩니다.

### 공통 비상 종료

창을 강제로 닫았거나 연결이 끊겼으면 [Modal 대시보드](https://modal.com/apps) 또는 아래 명령으로 확인합니다. 실행 시 표시된 `Modal app ID`와 일치하는 앱만 중지하며, 중지 후 다음 실행 전에 재배포해야 합니다.

```powershell
python -m modal app list
$appId = Read-Host "이번 실행의 Modal app ID"
python -m modal app stop $appId -y
python -m modal container list --app-id $appId --json
```

앱 상태가 `stopped`이고 컨테이너 목록이 `[]`이면 종료된 상태입니다. 임시 토큰이 남은 경우 `python -m modal workspace proxy-tokens list`에서 실행 로그의 토큰 이름을 대조해 `python -m modal workspace proxy-tokens delete <토큰-ID>`로 삭제합니다.

### 로컬 PostgreSQL (`pgvector`)

Docker Desktop 실행 후 루트에서 아래 명령으로 `pgvector/pgvector:pg17` 컨테이너를 기동할 수 있습니다.

```powershell
docker compose up -d --wait
```

[로컬 DB 초기 구성과 권한 검사](docs/database/local-setup.md)에 따라 신규 DB는 계정 생성 → Flyway 실행 → 업무 권한 부여 순서로 준비합니다. 이미 구성한 DB는 검사만 실행할 수 있습니다.

기본 실행은 DB 없이 HTTP 세션을 사용합니다. `db` 프로필에서는 기동 시 Flyway가 [V1](src/main/resources/db/migration/V1__create_chat_schema.sql)을 적용하고 `beyond.flyway_schema_history`에 기록합니다. 이어서 Hibernate가 업무 테이블 6개의 JPA 매핑을 검증하며, `beyond.member` 회원 인증 세션으로 대화를 PostgreSQL에 저장합니다.

신규 개발 DB에 연결할 때는 `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`를 설정합니다. [계정 분리](docs/database/standards/access.md) 시 `SPRING_FLYWAY_USER`와 `SPRING_FLYWAY_PASSWORD`에 마이그레이션 계정을 지정합니다. 이 계정이 `beyond` 스키마를 소유하거나 생성할 수 있어야 합니다. 기존 테이블이 있는 DB는 이력과 구조를 대조한 뒤 별도로 전환합니다.

```powershell
.\gradlew.bat bootRun --args="--spring.profiles.active=db"
```

## 검증

- 로컬 검증(GPU 미임대): `.\gradlew.bat check`, `npm.cmd --prefix frontend test`, `python -X utf8 inference/test_dev.py`
  - Java와 프론트엔드는 서식 검사를 함께 실행합니다. Windows 화면 테스트는 Chrome이 없으면 Edge를 사용합니다.
- 기본 Java 검사에서 건너뛰는 [JPA 매핑과 Repository 검사](docs/database/README.md#jpa-매핑과-repository-검사)는 폐기 가능한 PostgreSQL 17에서 별도로 실행합니다.
- **실제 GPU 비용이 발생할 수 있는 검증:** 빌드 후 `python -X utf8 inference/run.py --check`를 실행합니다. 합성 CSV 첨부, 새로고침 복원, 후속 질문과 새 대화 초기화를 확인한 뒤 자동 종료합니다.

## 기술 스택

- **Backend:** Java 25 (Gradle Toolchain), Spring Boot 4.2.1, Gradle 9.9.4 (Wrapper), JTokkit
- **Frontend:** React, TypeScript, Vite
- **Inference:** Modal, vLLM, OpenAI 호환 `/v1/chat/completions`
- **Database (로컬 Compose):** PostgreSQL 17 (`pgvector/pgvector:pg17`), Flyway, Spring Data JPA

## 프로젝트 구조 및 설정 규칙

```text
BeyondThatSea/
├── AGENTS.md                    # 공통 에이전트 지침
├── docs/
│   ├── adr/                      # 설계 결정 및 트레이드오프 (ADR)
│   ├── database/                 # DB 설계 표준과 용어 사전
│   ├── architecture.md           # 서비스 아키텍처
│   ├── deployment.md             # 배포 및 무중단 전환 설계
│   ├── dlp.md                    # 외부 전송 정책 및 평가 설계
│   ├── features.md               # 구현된 기능과 제약
│   ├── inference.md              # 추론 모델 평가 기록
│   ├── someday.md                # 미확정 아이디어
│   └── todo.md                   # TODO 및 향후 계획
├── frontend/                     # React UI, 개발용 GPU 제어 서버, 브라우저 테스트
│   └── AGENTS.md                 # 프론트엔드 작업 지침
├── inference/                    # Modal 앱 및 실행기
│   └── AGENTS.md                 # 추론 작업 지침
├── gradle/wrapper/               # Gradle 9.9.4 Wrapper
├── scripts/db/                   # 로컬 DB 계정 생성, 권한 부여 및 검사
├── src/
│   ├── AGENTS.md                 # 백엔드 및 DB 작업 지침
│   ├── main/
│   │   ├── java/beyond/          # 애플리케이션 루트 패키지 (임시 그룹명 beyond)
│   │   └── resources/
│   │       └── application.properties
│   └── test/java/beyond/         # 테스트 패키지
├── build.gradle
├── docker-compose.yml            # 로컬 PostgreSQL(pgvector) 구동용
└── settings.gradle
```

- **네이밍 규칙:** 저장소와 프로젝트 대표 이름은 `BeyondThatSea`로 통일하며, 도메인 확정 전까지 그룹·루트 패키지는 임시로 `beyond`를 사용합니다.
- **민감 설정 관리:** API 키, DB 접속 정보, Modal 인증 정보 등 비밀 값은 `.gitignore`로 제외되는 로컬 설정 파일(`.env`, `application-local.*`, `application-prod.*`, `src/main/resources/config/key.properties`, `.modal.toml`) 또는 환경 변수로 관리합니다.
