# 추론 및 실행기 작업 지침

## 구조와 코드 작성

- `inference/app.py`는 Modal 배포 정의, `inference/run.py`는 공통 실행과 자원 정리, `inference/dev.py`는 개발용 전원 처리를 담당한다.
- 함수·변수는 `snake_case`, 클래스는 `PascalCase`, 상수는 `UPPER_SNAKE_CASE`를 사용하고 함수의 타입을 명확히 한다.
- Ruff(`inference/ruff.toml`)를 따르고 공백 4칸, 줄 너비 88칸을 기준으로 작성한다.
- `spring_server`는 Spring 프로세스를 종료한 뒤 임시 프록시 토큰을 삭제한다. 컨텍스트 관리자와 `finally`로 정리 순서를 유지하고 정상 종료와 예외 종료를 모두 검증한다.
- 모델 변경 시 [추론 평가 기록](../docs/inference.md)을 참고한다.

## 빌드·검증

- 개발 의존성 설치는 `python -m pip install -r inference/requirements-dev.txt`를 사용한다.
- 린트와 서식 검사는 `python -m ruff check inference`, `python -m ruff format --check inference`를 사용한다.
- import 정렬과 서식 적용은 `python -m ruff check --select I --fix inference` 후 `python -m ruff format inference`로 실행한다.
- 로컬 모의 테스트는 `python -X utf8 inference/test_dev.py`로 실행한다.
