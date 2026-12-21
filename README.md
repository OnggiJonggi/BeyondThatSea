# BeyondThatSea

현재 버전은 React 채팅 화면에서 Spring Boot를 통해 Modal L4 한 장의 `openai/gpt-oss-20b`에 질문하는 로컬 앱입니다. 로그인과 DB 없이 HTTP 세션당 한 번 질문할 수 있습니다. 답변은 SSE로 표시합니다.

**질문은 내용 검사나 마스킹 없이 그대로 외부로 전송됩니다.** 공개·합성 자료로만 사용하세요. 이전 대화와 첨부 파일은 보내지 않습니다. 로컬 추론과 민감정보 차단은 향후 목표입니다.

## 시작과 종료 (Windows PowerShell)

프로젝트 루트에서 실행합니다. JDK 25, Node.js와 npm, Python, Modal 계정이 필요합니다. 새 PC에서는 아래 명령으로 준비합니다. 이미 인증한 계정은 `modal setup` 단계를 건너뜁니다.

```powershell
python -m pip install -r inference/requirements.txt
python -m modal setup
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
.\gradlew.bat test bootJar
```

### 개발 화면에서 L4 켜기와 끄기

위 준비를 마친 후 프로젝트 루트에서 다음 명령만 실행합니다. 5173과 8080 포트를 비워 둡니다. 이 모드에서는 `inference/run.py`나 STS 서버를 따로 실행하지 않습니다.

```powershell
npm.cmd --prefix frontend run dev:gpu
```

1. [개발 화면](http://127.0.0.1:5173)을 엽니다. 기본값은 **L4 꺼짐**입니다. 이때 질문을 작성할 수 있고 전송은 잠깁니다.
2. 오른쪽 위 **L4 켜기**에서 비용 안내를 읽고 **실행하기**를 누릅니다. 임시 Modal 앱과 Spring Boot가 시작됩니다. vLLM이 준비되면 **사용 중**으로 바뀌고 질문을 보낼 수 있습니다. 기동 도중에는 **시작 취소**가 가능합니다.
3. **L4 끄기**를 누릅니다. 진행 중인 답변과 로컬 Spring 서버도 종료됩니다. 개발 화면은 계속 열려 있고 다음에 켜면 새 세션으로 시작합니다. 종료 확인 중에는 중복 실행이 차단됩니다.
4. **종료 미확인**이면 중복 실행하지 말고 터미널의 앱 ID를 확인한 뒤 아래 비상 종료 절차를 따릅니다. 정리가 끝나면 개발 서버를 다시 시작합니다. 개발 화면 자체를 닫으려면 터미널에서 Ctrl+C를 누릅니다.

**비용 주의** — 이 모드는 켜져 있는 동안 30초 간격으로 모델 상태를 확인해 L4 한 장을 유지합니다. 탭을 닫아도 즉시 종료되지 않습니다. 대기 비용을 제한하기 위해 준비 완료 또는 마지막 채팅 전송 요청으로부터 10분 후 자동 종료합니다. 기동도 10분으로 제한합니다. 이 전원은 같은 개발 서버에 연결된 모든 탭에 적용됩니다.

전원 API는 전용 Vite 개발 서버에서만 동작합니다. 일반 `npm run dev`와 배포용 빌드에서는 전원 UI를 제공하지 않습니다. 배포 시에는 `bootJar`로 생성한 JAR만 사용합니다. Spring에는 제어 API나 Python 실행 코드가 없으며, Spring 프로필 변경으로 활성화할 수 없습니다.

### 기존 방식으로 켜기 (질문 시 자동 할당)

```powershell
python -X utf8 inference/run.py
```

터미널에 `Open`이 표시되면 [채팅 화면](http://127.0.0.1:8080)을 엽니다. 기존 서버가 8080 포트를 사용 중이면 먼저 종료합니다. 코드가 바뀌면 위의 프론트엔드 빌드와 `bootJar`를 다시 실행합니다.

- 실행기가 임시 Modal 앱과 프록시 토큰을 생성합니다. 기본 환경은 `main`이며 다른 환경은 실행 전 `$env:MODAL_ENVIRONMENT`로 지정합니다. RBAC 환경에서는 생성한 토큰에 해당 환경 접근 권한을 부여합니다. 토큰은 Java 프로세스에 환경 변수로 전달합니다.
- 처음에는 CPU 컨테이너에서 모델을 전용 Volume에 받습니다. L4는 실제 질문 시 최대 한 장 할당되며 콜드 스타트로 첫 응답이 지연될 수 있습니다. 유휴 축소 설정은 60초입니다. 실행 중 GPU, CPU, 메모리와 저장소 등에 [Modal 요금](https://modal.com/pricing)이 적용될 수 있습니다.
- 질문을 접수하면 오류가 나도 같은 세션에서 재전송하지 않습니다. 새로고침하면 답변은 사라지고 사용 상태는 유지됩니다. **새 대화 시작**으로 새 세션을 만듭니다. 같은 쿠키를 공유하는 탭은 한 세션입니다.

### 기존 실행기 종료 및 공통 비상 종료

실행 터미널에서 **Ctrl+C**를 한 번 누르고 정리 완료까지 기다립니다. 브라우저 탭만 닫으면 실행기는 유지됩니다. 정상 종료 시 로컬 서버를 내리고 임시 토큰을 삭제한 뒤 Modal 임시 앱을 종료합니다. 다음 실행에 재사용할 모델 캐시는 남습니다.

창을 강제로 닫았거나 연결이 끊겼으면 [Modal 대시보드](https://modal.com/apps) 또는 아래 명령으로 확인합니다. 실행 시 표시된 `Modal app ID`와 일치하는 앱만 중지합니다.

```powershell
python -m modal app list
$appId = Read-Host "이번 실행의 Modal app ID"
python -m modal app stop $appId -y
python -m modal container list --app-id $appId --json
```

앱 상태가 `stopped`이고 컨테이너 목록이 `[]`이면 종료된 상태입니다. 강제 종료로 토큰이 남은 경우 `python -m modal workspace proxy-tokens list`에서 실행 로그의 임시 토큰 이름을 대조한 뒤 해당 ID만 `python -m modal workspace proxy-tokens delete <토큰-ID>`로 삭제합니다.

### 검증

- 로컬 모의 테스트는 `.\gradlew.bat test`, `npm.cmd --prefix frontend test`, `python -X utf8 inference/test_dev.py`로 실행합니다. 화면 테스트에는 Chrome이 필요합니다. 전원 테스트에서는 GPU를 임대하지 않습니다.
- **실제 GPU 비용이 발생할 수 있는 테스트**는 빌드 후 `python -X utf8 inference/run.py --check`로 실행합니다. Chrome에서 한국어 예시 질문을 한 번 보내고 답변, 중복 차단, 새 대화를 확인한 뒤 자동 종료합니다.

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
- [x] 로그인과 DB 없이 세션당 한 질문, 새 대화, 데스크톱·모바일 UI 검증
- [ ] Ollama / Modal 라우팅, DLP 가드레일, JPA/pgvector, Redis
