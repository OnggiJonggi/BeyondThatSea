# 프론트엔드 작업 지침

## 구조와 코드 작성

- 프론트엔드 설계·구현·검증은 에이전트가 전담한다. `frontend/src/`는 운영 UI, `frontend/dev/`는 개발 전용 GPU 제어, `frontend/tests/`는 브라우저 테스트이며 `frontend/src/`에서 `frontend/dev/`를 참조하지 않는다.
- 컴포넌트는 `PascalCase` 함수, 함수·변수는 `lowerCamelCase`, 이벤트 핸들러는 `handle…`, 콜백 속성은 `on…`을 사용한다. 재할당하지 않는 값은 `const`로 선언하고 제어문에 중괄호를 사용한다.
- 렌더링 중 부수 효과를 피하고 Hook은 컴포넌트나 사용자 정의 Hook 최상위에서 호출한다. 계산 가능한 값을 별도 상태로 저장하지 않는다.
- TypeScript strict를 유지하고 타입 전용 import에 `type`을 붙인다. 백엔드 API·SSE 호출은 `frontend/src/api.ts`에 둔다.
- `Session`과 `Message`의 모드별 확장 필드(`authRequired`, `authenticated`, `chatVersion`, `turnId`, `attachmentItems`)는 선택 필드로 유지해 무인증(`!db`)과 인증·DB(`db`) 모드를 함께 호환한다.
- 서식은 Prettier(`frontend/.prettierrc.json`)를 따르고 CSS 클래스는 소문자·하이픈으로 작성한다.

## 빌드·검증

- 개발 의존성 설치는 `npm.cmd --prefix frontend ci`, 서식 검사·적용은 `npm.cmd --prefix frontend run format:check`, `npm.cmd --prefix frontend run format`을 사용한다.
- 타입 검사와 운영 빌드는 `npm.cmd --prefix frontend run build`, 서식·Node·Playwright 모의 서버 테스트는 `npm.cmd --prefix frontend test`로 실행한다.
