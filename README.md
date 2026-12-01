# KJM-media-service

미디어 파일을 검사하고 MySQL 준비 기록, S3 저장, MySQL 완료 기록 순서로 처리하는 내부 서비스입니다. 저장된 객체는 키로 읽거나 관찰할 수 있으며, 저장 결과를 모르는 작업은 UUID로 복구할 수 있습니다.

Java 17, Spring Boot 4.1.2와 Gradle wrapper 9.9.2를 사용합니다. 최초 실행 시 Gradle 배포본과 의존성을 다운로드해야 할 수 있습니다.

로컬에서는 `.env.example`을 참고해 `.env`를 작성하고 IDE 실행 설정 등으로 환경 변수를 주입합니다.

- `MYSQL_URL`, `MYSQL_USERNAME`, `MYSQL_PASSWORD`는 미디어 MySQL 연결 정보입니다.
- Hikari는 새 연결마다 `SET SESSION lc_messages = 'en_US'`를 실행합니다. MySQL 오류 1062의 진단에서 위반한 제약 이름을 식별하기 위한 세션 설정입니다.
- `AWS_S3_BUCKET`은 미디어 버킷 이름이고 `AWS_REGION`은 버킷 리전입니다. 지정된 객체 경로가 있으면 `AWS_S3_PREFIX`에 입력합니다.
- 기존 실행 설정의 `MEDIA_S3_BUCKET`은 Spring에서 버킷 설정을 직접 덮어쓰므로 `AWS_S3_BUCKET`으로 이름을 바꾸고 이전 변수를 제거합니다.
- AWS 자격 증명은 AWS SDK의 기본 자격 증명 공급 체인을 통해 제공합니다.
- 로컬 SSO를 사용하면 `AWS_PROFILE`에 설정한 프로필 이름으로 `aws sso login --profile <프로필명>`을 실행합니다.

DB에 아래 마이그레이션을 적용한 후 `.\gradlew.bat bootRun`으로 실행합니다. 현재 HTTP 진입점이 없어 컨텍스트 시작 후 프로세스가 종료됩니다.

Windows에서 테스트:

```powershell
.\gradlew.bat test
```

이 명령은 파일 검사·저장·읽기, 준비 커밋과 PUT 및 완료 기록의 순서, 복구와 실패 처리, 루프백 HTTP 통신 및 ArchUnit 구조 규칙을 검사합니다. AWS SDK 저장·조회·키 충돌 검사는 격리된 Spring Boot 3 실행 환경의 테스트 전용 S3Mock을 사용합니다. `check`와 `build`도 이 테스트들을 포함합니다. 별도 S3 서버나 실제 AWS 자격 증명은 필요하지 않습니다. 일반 테스트 결과는 `build/reports/tests/test/index.html`에서, S3Mock 테스트 결과는 `build/reports/tests/s3MockTest/index.html`에서 확인합니다.

테스트를 환경별로 확인할 때는 다음 명령을 사용합니다.

| 명령 | 실행 범위 |
| --- | --- |
| `.\gradlew.bat test -x s3MockTest` | 단위·구조 검사와 전용 서버가 필요 없는 통합 검사. 실제 시그니처 판별, Spring Bean 조립, 루프백 HTTP 통신을 포함합니다. |
| `.\gradlew.bat test --tests '*ArchitectureConventionTest' -x s3MockTest` | 미디어 구조 검사와 허용·위반 예제만 실행합니다. |
| `.\gradlew.bat s3MockTest` | S3Mock과 AWS SDK를 연결하는 저장·읽기 통합 검사와 S3 읽기의 루프백 HTTP·입력 검증 7건 |
| `.\gradlew.bat mysqlTest --rerun` | 격리 MySQL 통합 검사를 실행합니다. 선택 설정으로 외부 루프백 S3Mock과의 조합 검사를 포함합니다. |

각 태스크의 JUnit XML은 `build/test-results/<태스크명>/TEST-*.xml`에 생성됩니다.

`ArchitectureConventionTest`는 운영 클래스에서 `com.louiekury.media.<업무 모듈>.<계층>`의 계층이 `application`, `domain`, `adapter` 중 하나인 패키지를 찾아 새 업무 모듈도 자동으로 확인합니다. 루트의 `global`, `config`, `shared`, `domain`은 공통 패키지로 취급합니다. 모듈 간 참조는 상대 모듈의 공개 입력 포트와 그 시그니처에서 사용하는 공개 애플리케이션 모델을 통해 연결합니다.

Java 서식은 `src/main/java`와 `src/test/java`에 적용합니다. `.\gradlew.bat spotlessApply`로 서식을 적용한 뒤 다음 명령으로 변경 없이 검사합니다.

```powershell
.\gradlew.bat spotlessCheck checkstyleMain checkstyleTest checkJavaFileEncoding
```

`check`에도 위 서식 검사가 포함됩니다. Spotless는 [Eclipse 프로필](config/format/eclipse-formatter.xml)로 들여쓰기와 줄바꿈을 맞추고 import를 정리합니다. [Checkstyle 규칙](config/checkstyle/checkstyle.xml)이 보고한 120자 초과, 탭, 와일드카드 import, 중괄호 누락은 파일과 줄을 확인해 수정합니다. 파일은 UTF-8(BOM 없음)과 LF로 저장해야 하며, Git은 Java 체크아웃에도 LF를 적용합니다.

현재 적용된 줄 길이 예외는 0건입니다. 나눌 수 없는 URL이나 외부 계약값에 예외가 필요하면 [Checkstyle 예외 목록](config/checkstyle/suppressions.xml)에 파일 하나를 특정하는 경로 정규식(`^`·`$` 사용)과 정확한 줄 번호 하나를 지정합니다. 검사 클래스는 `checks="^com\.puppycrawl\.tools\.checkstyle\.checks\.sizes\.LineLengthCheck$"`로 제한합니다. 값과 줄을 나눌 수 없는 이유를 주석에 적고, 앞뒤 줄의 길이 위반이 계속 검출되는지 확인합니다.

실제 MySQL 통합 테스트는 일반 `test`에서 제외되며 별도로 실행합니다. 테스트는 접속한 서버에 임의 이름의 `media_test_...` 데이터베이스를 생성하고 그 안에서 마이그레이션과 테이블 읽기·쓰기 등을 실행한 뒤 데이터베이스를 삭제합니다. **애플리케이션 데이터가 없는 격리된 테스트 전용 MySQL 서버**를 사용하세요. 테스트 계정에는 해당 임시 데이터베이스의 `CREATE`·`DROP`과 내부 테이블 생성·조회·삽입 등 테스트에 필요한 권한이 필요합니다. 강제 종료 등으로 정리가 중단되면 임시 데이터베이스가 남을 수 있습니다.

필수 환경 변수는 `MEDIA_TEST_JDBC_URL`, `MEDIA_TEST_DB_USER`, `MEDIA_TEST_DB_PASSWORD`입니다. JDBC URL에 기존 데이터베이스 이름은 선택 사항입니다. 예를 들어 이름이 없는 `jdbc:mysql://127.0.0.1:3306/` 또는 기존 데이터베이스를 지정한 `jdbc:mysql://127.0.0.1:3306/mysql`을 사용할 수 있습니다. 아래 예시의 주소와 사용자 이름은 테스트 환경에 맞게 바꾸세요. 비밀번호는 입력 중 화면에 표시되지 않으며, 기존 프로세스 환경 변수는 실행 후 복원합니다.

```powershell
$previousMediaTestUrl = $env:MEDIA_TEST_JDBC_URL
$previousMediaTestUser = $env:MEDIA_TEST_DB_USER
$previousMediaTestPassword = $env:MEDIA_TEST_DB_PASSWORD
$previousMediaTestS3Endpoint = $env:MEDIA_TEST_S3_ENDPOINT
try {
    $env:MEDIA_TEST_JDBC_URL = 'jdbc:mysql://127.0.0.1:3306/'
    $env:MEDIA_TEST_DB_USER = 'media_test_user'
    $secureMediaTestPassword = Read-Host 'MySQL 테스트 계정 비밀번호' -AsSecureString
    $mediaTestCredential = [System.Management.Automation.PSCredential]::new('media_test_user', $secureMediaTestPassword)
    $env:MEDIA_TEST_DB_PASSWORD = $mediaTestCredential.GetNetworkCredential().Password
    # 조합 검사도 실행할 때만 별도로 띄운 S3Mock의 HTTP 포트를 지정합니다.
    # $env:MEDIA_TEST_S3_ENDPOINT = 'http://127.0.0.1:9090'
    .\gradlew.bat mysqlTest --rerun
} finally {
    $env:MEDIA_TEST_JDBC_URL = $previousMediaTestUrl
    $env:MEDIA_TEST_DB_USER = $previousMediaTestUser
    $env:MEDIA_TEST_DB_PASSWORD = $previousMediaTestPassword
    $env:MEDIA_TEST_S3_ENDPOINT = $previousMediaTestS3Endpoint
    Remove-Variable secureMediaTestPassword, mediaTestCredential -ErrorAction SilentlyContinue
}
```

`mysqlTest`는 Spring Boot 4 애플리케이션과 격리 MySQL을 사용합니다. V1 행을 만든 뒤 V2~V4를 적용해 기존 행과 조회 순서가 보존되는지 확인합니다. 실제 MySQL과 S3 출력 포트 대역을 연결해 DB 커밋 순서, 완료 갱신 경쟁, 완료 커밋 롤백과 응답 유실을 검사합니다. 결과는 `build/reports/tests/mysqlTest/index.html`에서 확인합니다. 필수 환경 변수 누락이나 연결·권한 오류가 발생하면 테스트는 실패합니다.

`MEDIA_TEST_S3_ENDPOINT`는 별도 프로세스로 띄운 테스트 전용 S3Mock의 `http://127.0.0.1:<포트>` 주소입니다. 조합 검사는 이 주소에 임시 버킷을 만들고 실제 격리 MySQL과 함께 업로드·복구를 실행합니다. 주소를 비워 두면 조합 검사만 건너뜁니다. `s3MockTest`는 자체 S3Mock을 실행합니다.

## 내부 업로드

JPEG, PNG, WebP 및 게시글용 MP4의 기본 식별 정보와 실제 읽은 크기를 확인합니다. 파일 전체의 안전성이나 재생 가능성은 보장하지 않습니다. 검사 도중 출력된 데이터는 임시 데이터이며 호출자가 실패 시 폐기해야 합니다.

내부 업로드 진입점 `CreatePreparedUploadUseCase.createPreparedUpload`는 신뢰된 호출자로부터 업로더 UUID·용도·파일명·MIME·입력 스트림을 받습니다. 스트림은 호출자가 닫습니다. 호출마다 새 작업 UUID와 객체 키를 발급합니다.

1. 검증한 임시 파일의 전체 SHA-256을 구합니다. 원래 파일명·검증된 MIME·실측 바이트 수·SHA-256을 `PREPARED` 행에 함께 기록하고 별도 트랜잭션으로 커밋합니다.
2. 준비 커밋을 확인하면 같은 임시 파일을 같은 키와 SHA-256으로 조건부 PUT 한 번 전송합니다.
3. PUT과 임시 파일 정리가 끝나면 별도 트랜잭션에서 같은 준비 기록을 `COMPLETED`로 갱신합니다. 완료 커밋을 확인한 뒤 작업 UUID, S3 저장 결과, 완료 시각을 반환합니다.

업무 실패는 `com.louiekury.media.domain.exception.BusinessException.getErrorCode()`로 분류합니다. DB 기록을 시도한 뒤에는 `PreparedUploadException.getJobId()`로 시도한 작업 UUID를, `getCause()`로 원래 예외를 얻습니다.

| 오류 코드 | 호출자가 확인할 내용 |
| --- | --- |
| `INVALID_UPLOAD_INPUT` 또는 파일 검증 코드 | 파일명·메타데이터나 파일 내용이 검증을 통과하지 못했습니다. 준비 업로드의 PUT 횟수는 0회입니다. |
| `UPLOAD_JOB_ID_CONFLICT`, `UPLOAD_OBJECT_KEY_CONFLICT` | 각각 MySQL 작업 PK와 객체 키의 중복입니다. 확인된 다른 쓰기 실패는 `UPLOAD_JOB_WRITE_FAILED`로 분류합니다. |
| `UPLOAD_JOB_COMMIT_OUTCOME_UNKNOWN` | 준비 커밋에서 발생하면 PUT 횟수는 0회이며 준비 행이 남아 있을 수 있습니다. 완료 커밋에서 발생하면 PUT은 끝났으며 완료 행을 확인하지 못한 상태입니다. 두 경우 모두 같은 UUID로 복구를 호출합니다. |
| `UPLOAD_JOB_COMPLETION_CONFLICT` | PUT은 성공했습니다. 완료 조건에 맞는 준비 행이나 같은 작업의 완료 행을 확인할 수 없으므로 같은 UUID로 상태를 다시 확인합니다. |
| `STORAGE_KEY_CONFLICT`, `STORAGE_CONCURRENT_CONFLICT`, `STORAGE_REJECTED`, `STORAGE_OUTCOME_UNKNOWN` | 커밋 후 보낸 조건부 PUT의 기존 키 충돌, 동시 충돌, 거부, 결과 불명입니다. `StorageException.getKey()`와 원인을 확인합니다. |
| `STORED_CLEANUP_FAILED` | PUT은 성공했고 완료 갱신 전 임시 파일 정리가 실패했습니다. 원인인 `StoredCleanupException.getStorageResult()`로 저장 키·형식·바이트 수를 얻고 같은 UUID로 복구를 호출합니다. 선행 실패 뒤 정리까지 실패했다면 선행 예외의 `getSuppressed()`에 정리 오류가 남습니다. |

## 내부 복구

신뢰된 호출자는 `RecoverUploadJobUseCase.recoverUploadJob(UUID)`에 기존 작업 UUID를 전달합니다. 이미 `COMPLETED`인 작업은 최초 완료 시각을 반환합니다. `PREPARED` 작업은 객체를 관찰해 키·크기·MIME·`FULL_OBJECT` SHA-256이 준비 기록과 모두 일치할 때 완료합니다. 최초로 완료를 커밋한 호출의 시각을 저장합니다. 여러 호출이 같은 작업을 처리하면 이후 호출은 그 완료 기록과 시각을 읽습니다. 복구의 S3 호출은 객체 관찰에 한정됩니다.

| 결과 | 의미 |
| --- | --- |
| `COMPLETED` | 새로 완료했거나 동일 작업의 기존 완료 기록을 읽었습니다. `getCompletedAt()`으로 완료 시각을 확인합니다. |
| `JOB_NOT_FOUND`, `OBJECT_ABSENT` | 조회 시점에 작업 행이나 객체를 관찰하지 못했습니다. DB 커밋이나 PUT이 지연될 수 있으므로 같은 UUID를 다시 확인합니다. |
| `MISSING_EXPECTED_METADATA`, `MISSING_OBJECT_METADATA`, `METADATA_MISMATCH` | 기존 행이나 S3 응답에 검증 정보가 없거나 일치하지 않아 완료를 보류합니다. |
| `OBSERVATION_FAILED`, `COMPLETION_CONFLICT`, `COMPLETION_FAILED` | S3 조회 실패, 완료 조건 충돌, DB 완료 실패를 각각 나타냅니다. 예외가 있는 경우 `getFailure()`로 원인을 확인하고 같은 UUID로 재시도합니다. |

`RecoverUploadJobUseCase.recoverPreparedUploadJobs(GetPreparedUploadJobsQuery)`는 기준 시각 이하의 `PREPARED` 기록을 수정 시각과 작업 UUID의 DB 바이트 순서로 한 페이지 처리합니다. 페이지 크기는 1~100입니다. 다음 페이지에는 같은 기준 시각과 결과의 `getNextCursor()`를 전달하고, 빈 페이지에서 순회를 마칩니다. 순회 중 새로 기록됐거나 변경됐거나 아직 보류인 작업은 다음 순회에서 다시 확인합니다.

사용자용 `READY` 확정과 인증은 공개 업로드 연결에서 다룹니다. 설계 경로는 Gateway에서 `POST /media-service/api/media`, 컨트롤러에서 `POST /api/media`입니다. 자동 재검사와 장기 보류 대응은 만료 정리 단계에서 다룹니다.

S3Mock과 로컬 통신 검사는 실제 AWS의 동작을 보증하지 않습니다. 실제 AWS, HTTP 서버 및 이들 사이의 복구는 아직 검증하지 않았습니다.

내부 읽기 포트는 객체 키로 S3 파일을 스트림으로 반환합니다. 호출자는 읽기 완료·중단·실패 시 스트림을 닫아야 하며, 완료 전 닫으면 남은 다운로드를 중단합니다. 요청 중 객체 부재와 저장소 장애는 구분하고, 스트림을 받은 뒤 읽기 오류는 IOException으로 전달합니다. 조회 결과만으로 저장 완료나 삭제의 안전성을 판단하지 않습니다. 파일 제공에 필요한 권한 검사와 HTTP API는 아직 없습니다.

## MySQL 마이그레이션

마이그레이션은 수동입니다. 빈 DB에서는 V1 → V2 → V3 → V4 순서로 각각 한 번 적용하고 기존 DB에서는 아직 적용하지 않은 마이그레이션을 순서대로 적용합니다. 저장소 루트에서 MySQL 클라이언트를 실행하고 대상 DB를 선택한 뒤 필요한 줄을 입력합니다.

```sql
source src/main/resources/db/migration/V1__create_upload_job.sql;
source src/main/resources/db/migration/V2__add_upload_job_metadata.sql;
source src/main/resources/db/migration/V3__index_upload_job_candidates.sql;
```

V4 적용 직전에 구버전 인스턴스를 모두 중지하고, 기존 작업 상태가 정확히 `PREPARED`인지 조회합니다.

```sql
SELECT COUNT(*) AS unexpected_status_rows
FROM upload_job
WHERE CAST(status AS BINARY) <> 'PREPARED';
```

결과가 0일 때만 V4를 적용합니다. 비표준 상태가 있으면 적용을 멈추고 해당 행과 발생 원인을 확인한 뒤 정비 방법을 결정합니다.

```sql
source src/main/resources/db/migration/V4__complete_upload_job.sql;
```

V4 적용이 끝나면 신버전을 시작합니다. 첫 `COMPLETED` 행이 생긴 뒤에는 구버전이 그 상태를 읽을 수 없습니다. 완료 쓰기를 중단해야 할 경우에는 두 상태를 읽을 수 있는 버전을 유지합니다.

V1에서 생성한 행은 파일명·MIME·크기가 모두 NULL입니다. V4 이전 행의 SHA-256도 NULL입니다. 시간은 UTC 기준이며 마이크로초 정밀도를 사용합니다.
