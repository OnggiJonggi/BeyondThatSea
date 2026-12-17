# BeyondThatSea

대외비 데이터의 외부 유출을 방지하기 위해 **사내 온프레미스 로컬 AI(Ollama)**와 **외부 서버리스 GPU(Modal + vLLM)**를 상황에 따라 선택·라우팅할 수 있는 **하이브리드 AI 채팅 웹 서비스**입니다.

로컬 sLLM과 외부 GPU 서빙 환경을 Spring Boot 백엔드에서 **공통 OpenAI 호환 API(`/v1/chat/completions`, SSE 스트리밍)**로 추상화하고 보안·동시성·성능 관측을 통합하는 백엔드 엔지니어링에 초점을 맞추고 있습니다.

---

## 프로젝트 컨셉 및 추론 모드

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
- **Framework:** Spring Boot 4.2.0
- **Build Tool:** Gradle 9.9.4 (Wrapper 포함)
- **Dependencies:**
  - `spring-boot-starter-webmvc`
  - `spring-boot-starter-security`
  - `spring-boot-starter-validation`
  - `spring-boot-starter-actuator`
  - `lombok`, `spring-boot-devtools`, `spring-boot-configuration-processor`

### 확장 도입 예정 (아키텍처 설계 계획)
- **AI Serving:** Ollama (Windows 네이티브), Modal + vLLM (Python 3.14)
- **Database / Cache:** PostgreSQL (`pgvector`), Spring Data JPA, Redis
- **Messaging / Streaming / Infra:** SSE 스트리밍, 메시지 큐(백프레셔·동시성 제어), Docker

---

## 프로젝트 구조 및 설정 규칙

```text
BeyondThatSea/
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
- [ ] Windows 11 Python 3.14 및 Modal CLI 인증 구성
- [ ] Modal vLLM 최소 추론 엔드포인트 배포 및 OpenAI 호환 API 테스트
- [ ] 전체 백엔드 아키텍처 설계 및 구현 (Ollama / Modal 라우팅, DLP 가드레일, JPA/pgvector, Redis, SSE)
