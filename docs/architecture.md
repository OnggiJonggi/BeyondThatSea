# 아키텍처 참고

현재 동작은 [기능 문서](features.md), 확정된 설계 결정은 [ADR](adr/README.md), 구현 과제는 [TODO](todo.md)를 참고한다.

## 추론 서비스 선정

Modal 선정 근거, 비교 대안 및 전환 조건은 [ADR 0003](adr/0003-external-gpu-service-selection.md)을 참고한다.

- Modal 종속성은 배포 계층에 두고 백엔드는 OpenAI 호환 API를 사용한다.
- 공식 vLLM 이미지와 영구 볼륨의 모델 캐시를 사용한다. 배포 자동화 도입 시 GitHub Actions에서 `modal deploy`를 실행하는 방안을 검토한다.
- 단일 공급자 MVP에서는 Spring AI 도입 대신 Java HttpClient와 Spring MVC SseEmitter로 원문, vLLM 옵션, 303 응답 및 SSE를 제어한다. 채팅 POST의 자동 재시도는 중복 추론을 일으킬 수 있다.

## 사내 AI 운영 설계 (제안)

- 주력 모델은 독립 추론 서비스로 준비하고 수요에 따라 같은 모델의 복제본 수를 조절한다. 개발 검증용 단일 GPU 제한을 운영 아키텍처의 제약으로 확대하지 않는다.
- 모델별 피크 요청률, 입력·출력 토큰, 동시 스트림, 대기열, 첫 표시 토큰 P95로 용량을 정한다.
- Spring Boot는 사용자·부서 권한, 데이터 등급, 문서 접근 권한, 허용 모델, 동시 요청 한도, SSE 취소, 사용량·감사를 담당한다.
- 로컬 Ollama와 외부 Modal vLLM을 독립 배포하는 구조를 검토한다. 모의 서버로 요청 분산·과부하·장애 시나리오를 먼저 검증하고 GPU 확장 성능은 별도 측정한다.
- 외부 전송 경계는 [DLP 정책](dlp.md)을 따른다.

참고 사례는 [SK하이닉스 GaiA](https://news.skhynix.co.kr/ai-platform-gaia-launching-2025/), [Uber 게이트웨이](https://www.uber.com/blog/genai-gateway/), [한화솔루션 Bedrock](https://aws.amazon.com/ko/blogs/tech/hanwha-claude-cowork-on-bedrock/), [Google GKE 추론 자동 확장](https://docs.cloud.google.com/kubernetes-engine/docs/best-practices/machine-learning/inference/autoscaling)이다.
