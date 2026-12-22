# ADR-0001: Java 25 버전 선택

- **상태:** 확정 (`build.gradle`의 `JavaLanguageVersion.of(25)` 적용)
- **출처:** 바탕 화면 메모 `BeyondThatSea.md`에서 정리해 이관 (2026-12-22)

## 배경

로컬 Ollama나 Modal vLLM에 추론을 요청하고 SSE(Server-Sent Events)로 답변을 스트리밍하는 동안, 하나의 HTTP 연결이 수 초에서 수십 초 동안 대기(I/O Blocking)한다.

## 후보 비교

| 버전 | 특징 및 장점 | 단점 및 트레이드오프 |
| --- | --- | --- |
| **Java 17** | 기존 프로젝트에서 익숙한 LTS 버전 | JVM이 OS 커널 스레드를 1:1로 점유하며 대기 중 반납하지 못한다. 커널 스레드는 생성·전환 비용이 커서 무한히 늘릴 수 없고, Tomcat 기본 스레드 풀(200개)이 긴 AI 응답 대기로 쉽게 고갈된다. |
| **Java 21** | 가상 스레드(Virtual Threads)로 수천 개의 동시 I/O 대기를 가볍게 처리 가능 | `synchronized` 블록을 만나면 플랫폼 스레드에 고정되는 핀닝(Pinning) 이슈가 남아 있다. |
| **Java 25** | 가상 스레드 핀닝 이슈가 해소됨. 공개 이후 1년 이상 지나 주요 라이브러리와의 호환성 이슈가 적음 | 기존 Java 17 기반 프로젝트 대비 최신 스택이므로 신규 의존성 추가 시 호환성과 Gradle 설정을 확인해야 함 |

## 결정

**Java 25**를 런타임 및 Gradle Toolchain 버전으로 채택한다.

## 결과 및 참고

- `build.gradle`에서 `JavaLanguageVersion.of(25)`로 고정한다.
- PostgreSQL(`pgvector`), Spring Data JPA, Redis 등 신규 의존성 추가 시 Java 25 및 Spring Boot 4.2.1과의 호환성을 함께 확인한다.
