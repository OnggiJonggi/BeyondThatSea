# BeyondThatSea 코드 작성 규칙

새 코드와 기존 코드, 테스트에 같은 기준을 적용한다. 서식은 저장소의 도구 설정을 따르고 이름, 책임 분리, 오류 처리와 테스트 범위는 코드 리뷰에서 확인한다.

## 공통 원칙

- 소스는 UTF-8과 LF로 저장하고 파일 끝에 줄바꿈을 둔다. Windows 배치 파일은 CRLF를 유지한다. [EditorConfig](../.editorconfig)와 [Git 설정](../.gitattributes)을 함께 사용한다.
- 클래스와 함수의 역할이 드러나는 영어 이름을 쓴다. 단위가 모호한 숫자에는 `idleMs`, `ENGINE_STARTUP_TIMEOUT_SECONDS`처럼 단위를 표기하거나 `Duration`을 쓴다.
- 실패 조건을 먼저 처리해 중첩을 줄인다. 서로 다른 이유로 바뀌는 로직은 분리한다. 한 번만 쓰는 구현을 위해 미리 계층을 만들지 않는다.
- 주석은 한국어로 제약이나 이유를 설명한다. 예외는 복구하거나 처리할 수 있는 경계에서 잡는다. 무시하거나 검사에서 제외해야 할 때는 범위를 최소화하고 이유를 남긴다.
- 질문 원문, 인증 정보, 외부 오류 본문을 로그나 사용자 오류 메시지에 넣지 않는다. 리팩터링할 때 API 경로, 세션·CSRF 처리, SSE 이벤트, 실행기 신호와 종료 순서를 보존한다.
- 테스트 이름에 기대 동작을 담고 준비, 실행, 검증이 구분되게 쓴다. 버그 수정에는 재현 테스트를 추가한다. 기본 검증은 합성 데이터와 모의 서버로 실행한다.

## 언어별 기준

| 대상 | 서식 도구 | 들여쓰기 | 줄바꿈 목표 |
| --- | --- | --- | --- |
| Java | [Spring Java Format](https://github.com/spring-io/spring-javaformat) | 탭 1개, 표시 폭 4칸 | 120열 |
| TypeScript, TSX, MJS, CSS, HTML, JSON | [Prettier](https://prettier.io/docs/options) | 공백 2칸 | 80열 |
| Python | [Ruff](https://docs.astral.sh/ruff/configuration/) | 공백 4칸 | 88열 |

줄 너비는 포매터의 줄바꿈 기준이다. 긴 URL, 문자열, 테스트 데이터는 값을 보존한다. Gradle 스크립트도 탭을 사용하며 Java 포매터의 검사 범위는 Java 소스와 테스트다.

### Java와 Spring

- 클래스와 레코드는 `PascalCase`, 메서드와 변수는 `lowerCamelCase`, 상수는 `UPPER_SNAKE_CASE`로 쓴다. 제어문은 한 줄이어도 중괄호로 감싼다. 와일드카드 import를 피하고 정적 import는 마지막에 분리한다.
- 필수 의존성은 [생성자 주입](https://docs.spring.io/spring-framework/reference/core/beans/dependencies/factory-collaborators.html)과 `final` 필드를 사용한다. 단순 주입에는 `@RequiredArgsConstructor`, 매개변수 설정이 필요하면 명시적 생성자를 쓴다.
- HTTP 요청과 응답은 컨트롤러에서 처리한다. 세션 상태는 [ChatSession](../src/main/java/beyond/chat/ChatSession.java)에, 추론 요청과 응답 파싱은 [ModalClient](../src/main/java/beyond/chat/ModalClient.java)에 둔다. 단순 요청·응답 데이터는 `record`를 우선한다.

### React와 TypeScript

- 컴포넌트는 `PascalCase` 함수로 선언한다. 함수와 변수는 `lowerCamelCase`, 이벤트 처리 함수는 `handle…`, 콜백 속성은 `on…`으로 쓴다. 재할당하지 않을 때는 `const`를 쓰고 제어문에 중괄호를 둔다.
- [React 규칙](https://react.dev/reference/rules)에 따라 렌더링 중 부수 효과를 피하고 Hook은 컴포넌트나 사용자 정의 Hook 최상위에서 호출한다. 계산 가능한 값은 별도 상태로 저장하지 않는다.
- [TypeScript strict](https://www.typescriptlang.org/tsconfig/strict.html)를 유지하고 타입 전용 import에 `type`을 붙인다. 채팅 HTTP·SSE 처리는 [api.ts](../frontend/src/api.ts)에 둔다. 운영 코드에서 개발 전용 `frontend/dev/`를 가져오지 않는다.
- JS·TS 문자열의 작은따옴표와 문장 끝 세미콜론 생략은 [JavaScript Standard Style](https://standardjs.com/rules.html)과 같은 기존 프로젝트 선택이다. JSX 속성은 큰따옴표를 쓰며 세부 예외는 [Prettier 설정](../frontend/.prettierrc.json)을 따른다. CSS 클래스는 소문자와 하이픈을 쓴다.

### Python과 Modal

- [PEP 8](https://peps.python.org/pep-0008/)에 따라 함수와 변수는 `snake_case`, 클래스는 `PascalCase`, 상수는 `UPPER_SNAKE_CASE`로 쓴다. 표준 라이브러리, 외부 패키지, 프로젝트 모듈 순으로 import를 묶는다.
- 문자열은 큰따옴표를 우선한다. 줄 너비는 PEP 8의 기본 권장치 79열과 구분해 [Ruff 설정](../inference/ruff.toml)의 88열을 사용한다. 함수 인자와 반환값은 타입을 명확히 알 수 있는 곳부터 표기한다.
- 배포 정의는 `app.py`, 로컬 공통 실행과 자원 정리는 `run.py`, 개발용 전원 처리는 `dev.py`에 둔다. 프로세스와 임시 토큰은 예외가 발생해도 정리되도록 컨텍스트 관리자나 `finally`를 사용한다.

## 로컬 검사

프로젝트 루트에서 PowerShell로 실행한다. 개발 환경은 `npm.cmd --prefix frontend ci`와 `python -m pip install -r inference/requirements-dev.txt`로 준비한다. Gradle은 Wrapper로 실행한다.

| 대상 | 파일을 변경하지 않는 검사 | 서식 적용 |
| --- | --- | --- |
| Java | `.\gradlew.bat checkFormat` | `.\gradlew.bat format` |
| 프론트엔드 | `npm.cmd --prefix frontend run format:check` | `npm.cmd --prefix frontend run format` |
| Python | `python -m ruff check inference`와 `python -m ruff format --check inference` | `python -m ruff check --select I --fix inference` 후 `python -m ruff format inference` |

전체 검증은 아래 순서로 실행한다. 프론트엔드를 먼저 빌드해야 운영 JAR에 최신 정적 파일이 들어간다. Gradle `check`는 Java 서식을, npm `test`는 Prettier 서식을 함께 검사한다. Python은 두 Ruff 명령을 별도로 실행한다.

```powershell
npm.cmd --prefix frontend run build
npm.cmd --prefix frontend test
.\gradlew.bat check bootJar
python -m ruff check inference
python -m ruff format --check inference
python -X utf8 inference/test_dev.py
git diff --check
```

서식 적용 후 변경 범위를 검토하고 관련 검사를 다시 실행한다. 생성물과 잠금 파일은 직접 재정렬하지 않는다. 유료 GPU 실행과 배포는 위 검증에 포함되지 않는다.
