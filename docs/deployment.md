# 배포 및 무중단 전환 설계

## 배포 방향

AWS를 1순위로 검토하고 어려울 경우 Oracle Cloud 또는 Google Cloud를 검토한다. 구체적인 서비스, Terraform 도입과 공개 데모는 미확정이다.

- 사내 운영 환경은 React 정적 리소스와 Spring Boot를 함께 제공하는 구성을 검토하며 Ollama와 DB는 인터넷에 공개하지 않는다.
- 공개 데모는 합성·공개 데이터와 모의 SSE 응답을 사용하고 내부 서버 및 실사용 인증 정보를 분리한다.
- 호스팅 후보(조사 단계)는 Cloudflare Pages, Railway, Cloud Run, Neon pgvector이며, 선택 시 요금과 JVM 메모리, SSE 제한을 확인한다.

## CI/CD와 전환 (제안)

- 개발 환경은 Compose로 PostgreSQL 17·pgvector를 구성한다. 통합 검증에서 앱을 컨테이너로 실행하고 CI에서 검증한 동일한 이미지 다이제스트를 운영 환경으로 승격한다.
- AWS ECS Fargate와 ALB의 카나리 배포, Cloud Run 리비전별 트래픽 전환, OCI VM의 Nginx 전환을 후보로 검토한다.
- 구버전과 신버전의 DB 호환성, 준비 상태, 장기 SSE 요청 완료·재연결, 중복 추론 방지와 롤백을 검증한다. 배포 실습 후 비용 리소스의 정리도 검증한다.

참고 문서는 [Cloud Run 트래픽 전환](https://docs.cloud.google.com/run/docs/rollouts-rollbacks-traffic-migration), [ECS 카나리](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/canary-deployment.html), [Neon](https://neon.com/pricing), [Cloudflare R2](https://developers.cloudflare.com/r2/pricing/)이다.
