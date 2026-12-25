# 프론트엔드 작업 지침

## 구조와 코드 작성

- 프론트엔드 설계·구현·검증은 에이전트가 전담한다. `frontend/src/`는 운영 UI, `frontend/dev/`는 개발 전용 GPU 제어, `frontend/tests/`는 브라우저 테스트다. 운영 빌드에는 개발 전용 진입점을 포함하지 않는다.
- 컴포넌트는 `PascalCase` 함수, 함수와 변수는 `lowerCamelCase`, 이벤트 핸들러는 `handle…`, 콜백 속성은 `on…`을 사용한다. 재할당하지 않는 값은 `const`로 선언한다.
- 렌더링 중 부수 효과를 피하고 Hook은 컴포넌트나 사용자 정의 Hook 최상위에서 호출한다. 계산 가능한 값을 별도 상태로 저장하지 않는다.
- TypeScript strict를 유지하고 타입 전용 import에 `type`을 붙인다. 채팅 HTTP·SSE는 `frontend/src/api.ts`에 둔다.
- Prettier(`frontend/.prettierrc.json`)를 따르고 공백 2칸, 줄 너비 80칸을 기준으로 작성한다. CSS 클래스는 소문자·하이픈으로 작성한다.

## 빌드·검증

- 개발 의존성 설치는 `npm.cmd --prefix frontend ci`를 사용한다.
- 서식 검사 및 적용은 `npm.cmd --prefix frontend run format:check`, `npm.cmd --prefix frontend run format`을 사용한다.
- 타입 검사와 운영 빌드는 `npm.cmd --prefix frontend run build`를 사용한다.
- 서식, Node 및 Playwright 모의 서버 테스트는 `npm.cmd --prefix frontend test`로 실행한다.
