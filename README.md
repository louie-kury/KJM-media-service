# KJM-media-service

미디어 파일 업로드와 조회를 지원할 내부 파일 검사, S3 저장·읽기 및 업로드 준비 기록 기능입니다. HTTP API는 아직 제공하지 않습니다.

Java 17과 Gradle wrapper 9.9.2를 사용합니다. 최초 실행 시 Gradle 배포본과 테스트 의존성을 다운로드해야 할 수 있습니다.

Windows에서 테스트:

```powershell
.\gradlew.bat test
```

이 명령은 파일 검사·저장·읽기의 테스트와 로컬 통신 장애 테스트, 테스트 전용 S3Mock을 사용한 AWS SDK 저장·조회·키 충돌 테스트를 실행합니다. 테스트 결과는 `build/reports/tests/test/index.html`에서 확인할 수 있습니다. S3Mock은 테스트 의존성으로 실행되며 별도 S3 서버나 실제 AWS 자격 증명은 필요하지 않습니다.

실제 MySQL 통합 테스트는 위 명령에서 제외되며 별도로 실행합니다. 테스트는 접속한 서버에 임의 이름의 `media_test_...` 데이터베이스를 생성하고 그 안에서 마이그레이션과 테이블 읽기·쓰기 등을 실행한 뒤 데이터베이스를 삭제합니다. **애플리케이션 데이터가 없는 격리된 테스트 전용 MySQL 서버**를 사용하세요. 테스트 계정에는 해당 임시 데이터베이스의 `CREATE`·`DROP`과 내부 테이블 생성·조회·삽입 등 테스트에 필요한 권한이 필요합니다. 강제 종료 등으로 정리가 중단되면 임시 데이터베이스가 남을 수 있습니다.

필수 환경 변수는 `MEDIA_TEST_JDBC_URL`, `MEDIA_TEST_DB_USER`, `MEDIA_TEST_DB_PASSWORD`입니다. JDBC URL에 기존 데이터베이스 이름은 선택 사항입니다. 예를 들어 이름이 없는 `jdbc:mysql://127.0.0.1:3306/` 또는 기존 데이터베이스를 지정한 `jdbc:mysql://127.0.0.1:3306/mysql`을 사용할 수 있습니다. 아래 예시의 주소와 사용자 이름은 테스트 환경에 맞게 바꾸세요. 비밀번호는 입력 중 화면에 표시되지 않으며, 기존 프로세스 환경 변수는 실행 후 복원합니다.

```powershell
$previousMediaTestUrl = $env:MEDIA_TEST_JDBC_URL
$previousMediaTestUser = $env:MEDIA_TEST_DB_USER
$previousMediaTestPassword = $env:MEDIA_TEST_DB_PASSWORD
try {
    $env:MEDIA_TEST_JDBC_URL = 'jdbc:mysql://127.0.0.1:3306/'
    $env:MEDIA_TEST_DB_USER = 'media_test_user'
    $secureMediaTestPassword = Read-Host 'MySQL 테스트 계정 비밀번호' -AsSecureString
    $mediaTestCredential = [System.Management.Automation.PSCredential]::new('media_test_user', $secureMediaTestPassword)
    $env:MEDIA_TEST_DB_PASSWORD = $mediaTestCredential.GetNetworkCredential().Password
    .\gradlew.bat mysqlTest
} finally {
    $env:MEDIA_TEST_JDBC_URL = $previousMediaTestUrl
    $env:MEDIA_TEST_DB_USER = $previousMediaTestUser
    $env:MEDIA_TEST_DB_PASSWORD = $previousMediaTestPassword
    Remove-Variable secureMediaTestPassword, mediaTestCredential -ErrorAction SilentlyContinue
}
```

결과는 `build/reports/tests/mysqlTest/index.html`에서 확인합니다. 환경 변수 누락이나 연결·권한 오류가 발생하면 테스트는 실패합니다.

JPEG, PNG, WebP 및 게시글용 MP4의 기본 식별 정보와 실제 읽은 크기를 확인합니다. 파일 전체의 안전성이나 재생 가능성은 보장하지 않습니다. 검사 도중 출력된 데이터는 임시 데이터이며 호출자가 실패 시 폐기해야 합니다.

저장 서비스는 검사한 임시 파일을 조건부 단일 PUT으로 전송하고 임시 파일을 정리합니다. 입력 스트림은 호출자가 닫습니다. S3 요청은 전용 클라이언트에서 한 번만 시도하며 결과가 불명확하면 키와 함께 오류를 반환합니다. 이를 복구할 영속 기록과 DB 연계가 없으므로 공개 업로드에는 연결하지 않습니다. 저장 성공 후 임시 파일 정리가 실패하면 저장 결과를 포함한 별도 오류를 반환합니다. 권한 검사는 후속 작업입니다.

S3Mock과 로컬 통신 검사는 실제 AWS의 동작을 보증하지 않습니다. 실제 AWS, HTTP 서버 및 이들 사이의 복구는 아직 검증하지 않았습니다.

내부 읽기 포트는 객체 키로 S3 파일을 스트림으로 반환합니다. 호출자는 읽기 완료·중단·실패 시 스트림을 닫아야 하며, 완료 전 닫으면 남은 다운로드를 중단합니다. 요청 중 객체 부재와 저장소 장애는 구분하고, 스트림을 받은 뒤 읽기 오류는 IOException으로 전달합니다. 조회 결과만으로 저장 완료나 삭제의 안전성을 판단하지 않습니다. 파일 제공에 필요한 권한 검사와 HTTP API는 아직 없습니다.

업로드 준비 기록은 JDBC `DataSource`를 통해 생성하고 작업 UUID로 조회합니다. MySQL JDBC 드라이버와 연결 설정은 호출자가 제공합니다. `src/main/resources/db/migration/V1__create_upload_job.sql`은 자동 실행되지 않으며 대상 DB를 선택한 MySQL 클라이언트에서 직접 한 번 적용합니다. 예를 들어 저장소 루트에서 실행한 MySQL 클라이언트의 프롬프트에 다음을 입력합니다.

```sql
source src/main/resources/db/migration/V1__create_upload_job.sql;
```

시간은 UTC 기준이며 마이크로초 정밀도를 사용합니다. 기록은 S3 저장 서비스와 아직 연결되지 않았고, `PREPARED` 또는 조회 부재만으로 객체의 존재나 삭제 가능 여부를 판단하지 않습니다. 커밋 실패 시 실제 저장 여부가 불명확할 수 있습니다.
