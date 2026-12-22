# BeyondThatSea

React 채팅 화면에서 Spring Boot를 통해 Modal L4 한 장의 `openai/gpt-oss-20b`와 대화하는 로컬 앱입니다. 로그인과 DB 없이 HTTP 세션에 대화를 유지하고 답변은 SSE로 표시합니다.

**질문, 이전 대화, 첨부 파일명과 내용이 검사나 마스킹 없이 외부 Modal로 전송됩니다.** 공개·합성 자료로만 사용하세요.

## 대화와 첨부 파일

- 클립 버튼으로 UTF-8 텍스트 파일을 여러 개 선택할 수 있습니다. 지원 확장자는 TXT, CSV, TSV, MD, LOG, JSON, XML, YAML, YML, HTML, CSS, JS, TS, PY, JAVA, SQL입니다. 브라우저에서 텍스트로 읽어 질문과 함께 보냅니다.
- 완료된 질문과 답변은 새로고침해도 유지되며 첨부는 파일명으로 표시됩니다. 같은 쿠키를 쓰는 탭은 대화를 공유합니다. 한 번에 한 요청만 처리하며 실패한 요청은 대화에 남지 않습니다. **새 대화 시작**, 세션 만료 또는 서버 종료 시 내역이 사라집니다.
- 후속 질문을 보내기 전에 기존 대화 본문(첨부 내용과 이전 요약 포함)을 JTokkit의 `o200k_base`로 계산합니다. 8,192토큰을 초과하면 오래된 6,144토큰씩 별도 모델 요청으로 요약합니다. 경계에 걸친 문자는 원문 쪽에 남겨 최근 2,048토큰 이상을 그대로 전달합니다. 화면의 대화 원문은 유지됩니다.
- 요약에는 추가 추론 시간과 비용이 들며 세부 정보가 누락될 수 있습니다. 새 질문과 새 첨부는 압축하지 않습니다. 대화 형식과 답변을 포함해 vLLM의 16,384토큰 한도를 넘으면 요청이 실패할 수 있습니다.

## 시작과 종료 (Windows PowerShell)

프로젝트 루트에서 실행합니다. JDK 25, Node.js와 npm, Python, Modal 계정이 필요합니다. 새 PC에서는 아래 명령으로 준비합니다. 이미 인증한 계정은 `modal setup` 단계를 건너뜁니다.

```powershell
python -m pip install -r inference/requirements.txt
python -m modal setup
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
.\gradlew.bat test bootJar
```

### Modal GPU 스냅샷 배포

[GPU Memory Snapshot](https://modal.com/docs/guide/memory-snapshots)은 배포된 앱에서만 생성됩니다. 최초 사용 전과 inference/app.py 변경 후에 다음 명령으로 배포합니다. 다른 환경을 사용한다면 배포와 실행 전에 같은 $env:MODAL_ENVIRONMENT 값을 지정합니다.

~~~powershell
python -m modal deploy inference/app.py
~~~

두 실행기는 같은 환경의 beyond-that-sea-gpt-oss 앱을 공유하므로 한 번에 하나만 실행합니다. 첫 요청에서 vLLM이 준비되면 스냅샷을 생성하고 이후 호환되는 컨테이너에서 복원합니다. 초기 몇 회는 생성 시간 때문에 느릴 수 있습니다. Modal의 Containers 탭에서 생성과 복원을 확인할 수 있습니다.

### 개발 화면에서 L4 켜기와 끄기

위 준비를 마친 후 프로젝트 루트에서 다음 명령만 실행합니다. 5173과 8080 포트를 비워 둡니다. 이 모드에서는 `inference/run.py`나 STS 서버를 따로 실행하지 않습니다.

```powershell
npm.cmd --prefix frontend run dev:gpu
```

1. [localhost:5173](http://localhost:5173) 또는 [127.0.0.1:5173](http://127.0.0.1:5173)을 엽니다. 두 주소는 L4 전원을 공유하지만 브라우저 세션은 별개입니다. **상태 조회 중**을 거쳐 Modal 추론 컨테이너가 0대이면 **L4 꺼짐**이 표시됩니다. 질문은 미리 작성할 수 있습니다.
2. 오른쪽 위 **L4 켜기**에서 비용 안내를 읽고 **실행하기**를 누릅니다. 배포된 Modal 앱에 연결하고 Spring Boot를 시작합니다. vLLM이 준비되면 **사용 중**으로 바뀌고 질문을 보낼 수 있습니다. 기동 도중에는 **시작 취소**가 가능합니다.
3. **L4 끄기**를 누릅니다. 진행 중인 답변과 로컬 Spring 서버도 종료됩니다. 개발 화면은 계속 열려 있고 다음에 켜면 새 세션으로 시작합니다. 종료 확인 중에는 중복 실행이 차단됩니다.
4. **종료 미확인**이면 중복 실행하지 말고 터미널의 앱 ID를 확인한 뒤 아래 비상 종료 절차를 따릅니다. 정리가 끝나면 개발 서버를 다시 시작합니다. 개발 화면 자체를 닫으려면 터미널에서 Ctrl+C를 누릅니다.

로컬 실행기가 없을 때는 GPU를 깨우지 않는 Modal 통계 API를 사용합니다. 꺼짐 상태에서는 30초, **외부 실행 중**이나 **조회 실패** 상태에서는 10초 간격으로 다시 확인합니다. 외부 실행 중은 로컬에서 관리하지 않는 컨테이너가 있다는 뜻입니다. 이 경우 중복 기동과 외부 컨테이너 종료를 막습니다.

**비용 주의** — 모델 파일 확인, 로컬 서버 시작, 추론 서버 준비 순서로 진행됩니다. 사용 중에는 30초 간격으로 모델 상태를 확인해 L4 한 장을 유지합니다. 모든 탭이 같은 전원과 남은 시간을 공유하며 탭을 닫아도 즉시 종료되지 않습니다. 준비 완료 또는 마지막 채팅 전송 요청으로부터 10분 후 연결을 끊습니다. 기동도 10분으로 제한합니다. GPU는 진행 중인 처리와 유휴 시간(60초)이 끝나야 해제되며 그때까지 과금될 수 있습니다.

전원 API는 전용 Vite 개발 서버에서만 동작합니다. 개발 전용 진입점은 `frontend/dev/main.tsx`이고 운영 진입점은 `frontend/src/main.tsx`입니다. 일반 `npm run dev`와 배포용 빌드에서는 전원 UI를 제공하지 않습니다. Spring에는 제어 API나 Python 실행 코드가 없으며, Spring 프로필 변경으로 활성화할 수 없습니다. `bootJar`는 개발 제어 파일이나 전원 API 문자열 등이 포함되면 빌드를 중단합니다. 운영 서버에는 이 JAR만 배포합니다.

### 기존 방식으로 켜기 (질문 시 자동 할당)

```powershell
python -X utf8 inference/run.py
```

터미널에 `Open`이 표시되면 [채팅 화면](http://127.0.0.1:8080)을 엽니다. 기존 서버가 8080 포트를 사용 중이면 먼저 종료합니다. 코드가 바뀌면 위의 프론트엔드 빌드와 `bootJar`를 다시 실행합니다.

- 실행기가 배포된 Modal 앱을 조회하고 임시 프록시 토큰을 생성합니다. 기본 환경은 `main`이며 다른 환경은 실행 전 `$env:MODAL_ENVIRONMENT`로 지정합니다. RBAC 환경에서는 생성한 토큰에 해당 환경 접근 권한을 부여합니다. 토큰은 Java 프로세스에 환경 변수로 전달합니다.
- 처음에는 CPU 컨테이너에서 모델을 전용 Volume에 받습니다. L4는 실제 질문 시 최대 한 장 할당되며 콜드 스타트로 첫 응답이 지연될 수 있습니다. 유휴 축소 설정은 60초입니다. 실행 중 GPU, CPU, 메모리와 저장소 등에 [Modal 요금](https://modal.com/pricing)이 적용될 수 있습니다.

### 기존 실행기 종료 및 공통 비상 종료

실행 터미널에서 **Ctrl+C**를 한 번 누르고 정리 완료까지 기다립니다. 브라우저 탭만 닫으면 실행기는 유지됩니다. 정상 종료 시 로컬 서버를 내리고 임시 토큰을 삭제합니다. 배포와 모델 캐시는 유지됩니다. 진행 중인 요청이나 초기화가 끝나고 유휴 시간이 지나면 L4가 0대로 축소됩니다. 그때까지 과금될 수 있습니다.

창을 강제로 닫았거나 연결이 끊겼으면 [Modal 대시보드](https://modal.com/apps) 또는 아래 명령으로 확인합니다. 실행 시 표시된 `Modal app ID`와 일치하는 앱만 비상 시 중지합니다. 다른 사용자도 영향을 받으며 다음 실행 전에 재배포해야 합니다.

```powershell
python -m modal app list
$appId = Read-Host "이번 실행의 Modal app ID"
python -m modal app stop $appId -y
python -m modal container list --app-id $appId --json
```

앱 상태가 `stopped`이고 컨테이너 목록이 `[]`이면 종료된 상태입니다. 강제 종료로 토큰이 남은 경우 `python -m modal workspace proxy-tokens list`에서 실행 로그의 임시 토큰 이름을 대조한 뒤 해당 ID만 `python -m modal workspace proxy-tokens delete <토큰-ID>`로 삭제합니다.

### 검증

- [코드 작성 규칙과 서식 검사](docs/CODING_STYLE.md)에 언어별 기준, 개발 도구 설치와 자동 정리 명령을 정리했습니다.
- 로컬 검증은 `.\gradlew.bat check`, `npm.cmd --prefix frontend test`, `python -X utf8 inference/test_dev.py`로 실행합니다. Java와 프론트엔드는 서식 검사도 실행합니다. Windows 화면 테스트는 Chrome이 없으면 Edge를 사용합니다. 전원 테스트에서는 GPU를 임대하지 않습니다.
- **실제 GPU 비용이 발생할 수 있는 테스트**는 빌드 후 `python -X utf8 inference/run.py --check`로 실행합니다. 합성 CSV 첨부, 새로고침 복원, 후속 질문과 새 대화 초기화를 확인한 뒤 자동 종료합니다.

---

## 향후 목표와 추론 모드

| 구분 | 사내 로컬 모드 (보안·저지연 우선) | 외부 GPU 서버 모드 (고품질 추론 우선) |
| :--- | :--- | :--- |
| **인프라 / 엔진** | Windows 11 Pro 네이티브 **Ollama** | **Modal** 서버리스 GPU + **vLLM** |
| **하드웨어** | RTX 3070 Laptop (VRAM 8GB) / RAM 32GB | Modal L4 (24GB) 등 서버리스 GPU |
| **모델 체급** | 4-bit 양자화(`Q4_K_M`) 7B~9B 경량 모델 | 14B~32B 중대형 오픈웨이트 모델 |
| **주요 용도** | 고객 정보·계약서·사내 규정 등 대외비 질의 | 복잡한 논리 추론, 코드 분석, 장문 작성 |

### 주요 구현 목표 (백엔드)
- **추론 공급자 추상화:** Ollama와 vLLM이 모두 제공하는 OpenAI 호환 API 및 SSE 스트리밍 규격을 기준으로 공급자를 추상화하여 설정·모드에 따라 라우팅
- **DLP 가드레일 (민감정보 필터):** 외부 모드 선택 상태에서 주민등록번호·전화번호·API 키 등 민감 패턴 감지 시 외부 전송을 차단하고 로컬 보안 모드로 전환 유도
- **성능 지표 관측:** 응답 메타데이터로 실행 환경, TTFT(첫 토큰 지연 시간), TPS(초당 토큰 수) 측정 및 제공
- **LAN 물리 망 분리 연동:** 로컬 추론 전용 노드(`OLLAMA_HOST=0.0.0.0`, TCP 11434)와 애플리케이션 서버 노드 분리 구성 지원

---

## 기술 스택

### 현재 프로젝트 기본 구성
- **Language / Runtime:** Java 25 (Gradle Toolchain)
- **Framework:** Spring Boot 4.2.1
- **Frontend:** React, TypeScript, Vite
- **Inference:** Modal, vLLM, OpenAI 호환 `/v1/chat/completions`
- **Build Tool:** Gradle 9.9.4 (Wrapper 포함)
- **Dependencies:**
  - `spring-boot-starter-webmvc`
  - `spring-boot-starter-security`
  - `spring-boot-starter-validation`
  - `spring-boot-starter-actuator`
  - `lombok`, `spring-boot-devtools`, `spring-boot-configuration-processor`

### 확장 도입 예정 (아키텍처 설계 계획)
- **AI Serving:** Ollama (Windows 네이티브)
- **Database / Cache:** PostgreSQL (`pgvector`), Spring Data JPA, Redis
- **Messaging / Infra:** 메시지 큐(백프레셔·동시성 제어), Docker

---

## 프로젝트 구조 및 설정 규칙

```text
BeyondThatSea/
├── frontend/                     # React UI와 브라우저 테스트
├── inference/                    # Modal 앱 및 실행기
├── gradle/wrapper/                # Gradle 9.9.4 Wrapper
├── src/
│   ├── main/
│   │   ├── java/beyond/           # 애플리케이션 루트 패키지 (임시 그룹명 beyond)
│   │   └── resources/
│   │       └── application.properties
│   └── test/java/beyond/          # 테스트 패키지
├── build.gradle
└── settings.gradle
```

- **네이밍 규칙:** 저장소 및 프로젝트 대표 이름은 `BeyondThatSea`로 통일되어 있으며, 도메인 확정 전까지 그룹/루트 패키지는 임시로 `beyond`를 사용합니다.
- **민감 설정 관리:** API 키, DB 접속 정보, Modal 인증 정보 등 비밀 값은 `.gitignore`에 의해 추적에서 제외되는 로컬 설정 파일(`.env`, `application-local.*`, `application-prod.*`, `src/main/resources/config/key.properties`, `.modal.toml`) 또는 환경 변수로 관리합니다.

---

## 진행 현황

- [x] 프로젝트 기획 및 외부 GPU 인프라(Modal) 트레이드오프 정리
- [x] Spring Boot 4.2.0 / Gradle 9.9.4 / Java 25 초기 프로젝트 생성 및 네이밍(`BeyondThatSea`) 통일
- [x] `.gitignore` 작성 (Windows 11, Spring STS, IntelliJ IDEA, VS Code, Gradle, Python/Modal, 민감 설정 예외)
- [x] Windows 11 Python 3.14 및 Modal CLI 인증 구성
- [x] Modal L4에서 GPT-OSS-20B 구동, React → Spring Boot → vLLM 요청 및 SSE 응답 확인
- [x] HTTP 세션 기반 연속 대화, 대화 내역 압축, 텍스트 파일 첨부, 새 대화
- [ ] Ollama / Modal 라우팅, DLP 가드레일, JPA/pgvector, Redis

## TODO

- [ ] 범용 업무용 시스템 프롬프트 작성 및 적용. 현재 앱은 시스템 메시지를 보내지 않습니다.
- [ ] 한 번에 입력할 수 있는 글자 수와 첨부 용량, 전체 요청 토큰 한도 초과 시 처리 정책 설계 및 구현
- [ ] AI 탈옥 방지를 위해 사용자 입력과 첨부 문서에서 탈옥 시도와 프롬프트 인젝션을 탐지하는 경량 분류 모델 도입 및 검증
