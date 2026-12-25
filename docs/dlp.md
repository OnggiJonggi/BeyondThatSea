# 외부 전송 정책과 DLP 평가 설계

## 전송 정책 (제안)

- 사내 Spring Boot가 문서 등급·출처, 사용자 열람 권한, 공급자별 전송 정책, 민감정보 탐지 결과를 조합해 허용 여부를 결정한다. 탐지 결과만으로 공개 등급을 부여하지 않는다.
- 외부 요청 직전에 전송할 전체 내용(대화 이력, 요약, 첨부, 검색 조각, 도구 결과)을 재검증하며 임베딩, OCR 및 로그에도 동일한 정책을 적용한다.
- 미분류 자료나 검사 실패 시 외부 전송을 차단하고 수정 또는 로컬 모드를 안내한다. 권한 없는 문서는 로컬에도 전달하지 않는다. 사용자 동의 후 로컬 모드로 전환하고 로컬 추론 장애 시 외부 추론으로 자동 우회하지 않는다.
- 모의 추론 서버에서 전송 금지 시나리오의 외부 요청이 0건인지 확인한다. DLP 구현은 [TODO](todo.md)에서 관리한다.

## 합성 평가 자료 후보

아래 후보는 조사 기록이며 도입 전에 출처, 배포 버전과 라이선스를 확인한다.

- 한국어 개인정보: [K-PII-Bench](https://github.com/woohyun212/k-pii-bench), [Veil-PII-Ko](https://huggingface.co/datasets/1T/veil-pii-ko-synth)
- 합성 사내 문서: [EnterpriseRAG-Bench](https://huggingface.co/datasets/onyx-dot-app/EnterpriseRAG-Bench), [Semiont Legal KB](https://github.com/The-AI-Alliance/semiont-legal-kb), [OrgSmith](https://github.com/peterzat/OrgSmith)
- 한국어 정책 판단·문서 구조 참고: [EnterpriseOps-KO-Policy](https://huggingface.co/datasets/ThakiCloud/EnterpriseOps-KO-Policy), [CorpBrain](https://github.com/dayainow/corp-brain) (문서 재배포 권한 미확인)

회사·부서, 문서 등급, 열람 권한, 공개일, 이력과 검색 결과를 별도로 합성한다. 민감정보 탐지 정답과 외부 전송 허용 여부를 분리해 라벨링한다. 동일 템플릿에서 파생된 데이터는 같은 분할에 두고 테스트 세트로 탐지 규칙을 튜닝하지 않는다.

샘플과 출처, 라이선스, 버전, SHA-256 및 적재 스크립트를 Git으로 관리하고 원본은 고정 리비전으로 받는 방안을 검토한다. 기본 데모는 외부 계정과 GPU 없이 실행되도록 설계한다.
