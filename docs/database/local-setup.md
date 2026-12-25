# 로컬 PostgreSQL 초기 구성과 권한 검사

저장소 루트에서 PowerShell 7.1 이상과 Docker Compose를 사용한다. 기본 관리자 `beyond`, DB `beyondthatsea`, 포트 `5432` 기준이다. Compose 환경 변수를 바꿨다면 명령의 접속 정보도 맞춘다.

**수동 설정을 마친 개발 DB는 1번과 4번만 실행한다.** 새 개발 DB는 순서대로 진행한다. 업무 테이블이 이미 있는데 Flyway 이력이 없다면 적용을 중단하고 [기존 DB 전환 계획](../adr/0005-flyway.md)을 확인한다. 운영 DB나 공유 클러스터에는 이 절차를 사용하지 않는다.

## 1. 실행 준비

컨테이너를 새로 만들었거나 SQL이 변경되면 세 파일을 다시 복사한다. 이 단계에서는 SQL을 실행하지 않는다.

```powershell
docker compose up -d --wait postgres
docker compose cp scripts/db/setup.sql postgres:/tmp/setup.sql
docker compose cp scripts/db/grant.sql postgres:/tmp/grant.sql
docker compose cp scripts/db/verify.sql postgres:/tmp/verify.sql
docker compose exec postgres psql -X -U beyond -d beyondthatsea -c '\dt beyond.*'
```

## 2. 신규 DB 준비

```powershell
docker compose exec postgres psql -X -U beyond -d beyondthatsea -f /tmp/setup.sql
```

[setup.sql](../../scripts/db/setup.sql)은 새로 만드는 계정에만 암호를 두 번씩 묻는다. `beyond_owner`와 `beyond_app`에 서로 다른 암호를 사용한다. 기존 암호는 유지한다. 클러스터에 역할을 만들고 현재 DB에 전용 스키마와 vector 확장을 준비한다. 공용 스키마의 PUBLIC 생성 권한을 회수하고 두 계정의 검색 경로를 설정한다. 기존 스키마 소유자나 역할 속성이 맞지 않으면 오류를 확인한 뒤 진행한다.

## 3. Flyway 실행과 업무 권한 부여

별도 PowerShell 창에서 다음 명령을 실행한다. 암호는 입력할 때 가려지지만 프로세스 환경 변수에 평문으로 남으므로 작업이 끝나면 서버를 종료하고 해당 창을 닫는다.

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://127.0.0.1:5432/beyondthatsea'
$env:SPRING_DATASOURCE_USERNAME = 'beyond_app'
$env:SPRING_DATASOURCE_PASSWORD = Read-Host 'beyond_app 암호' -MaskInput
$env:SPRING_FLYWAY_USER = 'beyond_owner'
$env:SPRING_FLYWAY_PASSWORD = Read-Host 'beyond_owner 암호' -MaskInput
.\gradlew.bat bootRun --args="--spring.profiles.active=db"
```

V1 적용과 서버 기동 성공을 확인한 뒤 원래 창에서 실행한다.

```powershell
docker compose exec postgres psql -X -h 127.0.0.1 -W -U beyond_owner -d beyondthatsea -f /tmp/grant.sql
```

[grant.sql](../../scripts/db/grant.sql)은 업무 테이블 6개의 조회·등록·수정과 요약 삭제만 허용한다. 검사를 통과하면 `COMMIT`이 표시된다. 오류가 나면 이번 변경은 롤백된다. 기존 과다 권한은 자동 회수하지 않으므로 `\dp beyond.*`와 `\du`로 부여 경로를 확인한다. 새 테이블은 별도로 검토한다.

## 4. 권한만 다시 검사

```powershell
docker compose exec postgres psql -X -h 127.0.0.1 -W -U beyond_owner -d beyondthatsea -f /tmp/verify.sql
$LASTEXITCODE
```

[verify.sql](../../scripts/db/verify.sql)은 데이터를 변경하지 않는다. V1 성공 이력과 실행자, 테이블 소유자, 앱의 스키마 권한 및 V1 테이블별 접근 권한을 검사한다. 마지막에 `DO`와 종료 코드 `0`이 나오면 통과다. 앱의 실제 로그인과 확장 상태는 아래 명령으로 별도 확인한다.

```powershell
docker compose exec postgres psql -X -h 127.0.0.1 -W -U beyond_app -d beyondthatsea -c "SELECT current_user, current_schema(), vector_dims('[1,2]'::vector);"
```

기대 결과는 `beyond_app`, `beyond`, `2`다. 앱을 다시 기동하면 Flyway는 V1을 검증하고 추가 적용 없이 종료한다. Spring Boot 서버는 계속 실행된다.
