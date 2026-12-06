# KJM-media-service

미디어 파일을 검사하고 MySQL 준비 기록, S3 저장, MySQL 완료 기록 순서로 처리합니다. 인증된 업로드에는 공개 미디어 ID를 반환합니다. 저장된 객체는 내부에서 읽거나 관찰할 수 있으며, 저장 결과를 모르는 작업은 UUID로 복구할 수 있습니다.

Java 17, Spring Boot 4.1.2와 Gradle wrapper 9.9.2를 사용합니다. 최초 실행 시 Gradle 배포본과 의존성을 다운로드해야 할 수 있습니다.

## 개발 서버 실행

[개발 배포 워크플로](.github/workflows/deploy-dev.yml)는 개발 서버의 Compose 설정으로 `media-service` 컨테이너를 실행하고 `SPRING_PROFILES_ACTIVE=dev`를 전달합니다. Spring은 Compose가 컨테이너에 주입한 환경 변수를 읽습니다. 서비스 기동과 실제 API·MySQL·S3 연동은 개발 서버에서 검증합니다.

- `MYSQL_URL`, `MYSQL_USERNAME`, `MYSQL_PASSWORD`는 미디어 MySQL 연결 정보입니다.
- `MEDIA_PORT`는 HTTP 포트이며 기본값은 `8082`입니다.
- `MEDIA_INTERNAL_TOKEN_SECRET`은 Gateway의 `GATEWAY_INTERNAL_TOKEN_SECRET`과 같은 원문 값으로 설정합니다. Base64 형태의 값이나 앞뒤 공백도 그대로 UTF-8 바이트로 변환하며 최소 32바이트가 필요합니다. 미설정 또는 빈 값이면 내부 토큰 인증이 실패하며, 값이 있고 32바이트 미만이면 서버 시작 시 설정 오류가 발생합니다. 실제 배포 값은 승인된 비밀 관리 경로로 주입합니다.
- Hikari는 새 연결마다 `SET SESSION lc_messages = 'en_US'`를 실행합니다. MySQL 오류 1062의 진단에서 위반한 제약 이름을 식별하기 위한 세션 설정입니다.
- `AWS_S3_BUCKET`은 미디어 버킷 이름이고 `AWS_REGION`은 버킷 리전입니다. 지정된 객체 경로가 있으면 `AWS_S3_PREFIX`에 입력합니다.
- 기존 실행 설정의 `MEDIA_S3_BUCKET`은 Spring에서 버킷 설정을 직접 덮어쓰므로 `AWS_S3_BUCKET`으로 이름을 바꾸고 이전 변수를 제거합니다.
- AWS 자격 증명은 AWS SDK의 기본 자격 증명 공급 체인을 통해 제공합니다.

개발 서버에서 검증하기 전에 [MySQL 마이그레이션](#mysql-마이그레이션) 적용 여부를 확인합니다.

## 인증 업로드

Gateway는 `POST /media-service/api/media`를 미디어의 `POST /api/media`로 전달합니다. 업로드 요청은 multipart의 `file` 파일 하나와 `usage` 텍스트 하나, 필수 `Idempotency-Key` 헤더를 보냅니다. 사용처는 `MEMBER_PROFILE`, `PET_PROFILE`, `POST_ATTACHMENT`, `HEALTH_ATTACHMENT`, `CONSULTATION_ATTACHMENT` 중 하나입니다. MP4는 `POST_ATTACHMENT`에서만 허용됩니다. HTTP에서 파일은 최대 100,000,000바이트, multipart 전체 요청은 최대 101,000,000바이트이며 형식별 파일 크기 검사를 추가로 거칩니다.

Gateway가 전달한 `X-Account-Id`와 `X-Internal-Token`은 각각 하나여야 합니다. 내부 토큰은 Bearer 접두사가 없는 compact JWT입니다. 미디어는 공유 키의 UTF-8 길이에 따라 32~47바이트에서 HS256, 48~63바이트에서 HS384, 64바이트 이상에서 HS512를 검증에 사용합니다.

미디어는 발급자 `iss=gateway`, 대상 배열 `aud=["media-service"]`, UUID 형식의 `jti`, 초 단위 발급·만료 시각 `iat`와 `exp`를 확인합니다. 발급 시각은 현재보다 최대 5초까지 앞설 수 있습니다. 만료 시각은 현재와 발급 시각보다 뒤여야 하며, 미디어가 허용하는 수명 상한은 300초입니다. Gateway의 기본 및 개발 발급 수명은 60초입니다. 토큰의 `sub`와 `accountId`는 헤더의 UUID와 일치해야 하며, 업로더는 검증된 계정에서 정합니다. [Gateway 공통 내부 토큰 계약](https://github.com/louie-kury/gateway/blob/2801a8b2ecbc460e3269b7ae12c8ae3db74b0161/docs/requirements.md#내부-토큰)

파일 저장과 공개 행 저장이 확인되면 `201 Created`를 반환합니다. `Location`은 `/media-service/api/media/{mediaId}`이고 `data`에는 공개 `mediaId`, 파일명, MIME, 크기, `fileUrl`, 용도, `READY` 상태, 생성 시각이 들어갑니다.

요청 키는 업로더별로 비교합니다. 영문 대·소문자, 숫자, 점, 밑줄, 하이픈으로 1~128자까지 허용하고 대·소문자를 구분합니다. 동일 키에 용도와 검증된 파일 정보가 같으면 기존 작업을 조회하거나 복구해 같은 공개 ID를 반환합니다. 같은 키의 재요청이 새 S3 PUT을 시작하는 횟수는 0회입니다. 키는 업로드 기록과 함께 보관합니다.

| 응답 | 의미 |
| --- | --- |
| `400 INVALID_UPLOAD_INPUT`, `400 INVALID_MEDIA_TYPE` | 요청 입력이나 파일 형식이 올바르지 않습니다. |
| `401 UNAUTHORIZED` | 검증 가능한 내부 토큰과 일치하는 계정 헤더가 필요합니다. |
| `409 IDEMPOTENCY_CONFLICT` | 같은 업로더의 요청 키가 다른 입력에 이미 사용됐습니다. |
| `413 FILE_TOO_LARGE`, `415 UNSUPPORTED_MEDIA_TYPE` | 요청 또는 파일의 크기 제한을 초과했거나 지원하지 않는 미디어 형식입니다. |
| `503 STORAGE_UNAVAILABLE` | 저장 결과를 확인할 수 없습니다. 같은 키로 기존 작업을 다시 확인할 수 있습니다. |
| `503 STORAGE_REJECTED` | 저장소의 PUT 거절이 확인됐습니다. 같은 키는 저장을 다시 시도하지 않습니다. |

## S3 직접 업로드

직접 업로드는 `POST_ATTACHMENT`의 JPEG·PNG·WebP 한 장(1~10,000,000바이트)을 지원합니다. 시작·완료는 기존 미디어 인증을 사용하고 파일 본문은 S3에 직접 보냅니다. Gateway에서는 아래 경로를 사용합니다. 미디어에 직접 요청할 때는 `/media-service` 접두사를 빼고 검증 가능한 내부 계정·토큰 헤더를 사용합니다.

1. 이미지의 실제 바이트 수로 시작을 요청합니다. `Idempotency-Key`는 [인증 업로드](#인증-업로드)의 형식과 같으며 직접 업로드 세션 안에서 업로더별로 비교합니다.

   ```http
   POST /media-service/api/media/uploads HTTP/1.1
   Authorization: Bearer <액세스 토큰>
   Idempotency-Key: example-photo-1
   Content-Type: application/json

   {"usage":"POST_ATTACHMENT","fileName":"photo.png","contentType":"image/png","fileSize":1024}
   ```

   첫 성공은 `201`, 동일 요청의 재시작은 같은 `uploadId`의 `200`입니다. `data`에는 `uploadId`, `method`, `uploadUrl`, `headers`, `uploadUrlExpiresAt`, `sessionExpiresAt`이 들어갑니다. `method`는 `PUT`입니다. 최초 URL의 남은 유효 시간이 1초 미만이면 후보 파일을 확인합니다. 후보가 없고 세션 안에 1초 이상이 남아 있으면 새 URL을 발급합니다. 후보 파일이 있거나 세션에 1초 미만이 남아 있으면 같은 `uploadId`를 반환하며 `uploadUrl`은 `null`입니다. 완료됐거나 처리 중인 세션도 같은 형식이며, URL 없이 응답받으면 같은 `uploadId`로 완료를 확인합니다.

2. 응답에 URL이 있으면 `headers`의 `If-None-Match: *`와 시작 요청에 신고한 길이의 파일 본문을 S3에 보냅니다. `Content-Length`도 서명 대상입니다. 일반 HTTP 클라이언트는 정확한 길이를 보내고, 브라우저에서는 고정 길이 `File`을 본문으로 넘겨 브라우저가 길이를 설정하게 합니다. S3 요청에 미디어 인증 헤더나 쿠키를 보내지 않습니다. 아래 예시는 `<uploadUrl>`을 응답에서 받은 값으로 바꿉니다. 서명 URL과 인증값은 로그·공유 기록에 남기지 않습니다.

   ```powershell
   curl.exe --request PUT --header 'If-None-Match: *' --data-binary '@photo.png' '<uploadUrl>'
   ```

3. 파일을 보낸 뒤 같은 세션의 완료를 본문 없이 요청합니다. S3 PUT의 `2xx`만으로 미디어가 준비됐다고 처리하지 않습니다.

   ```http
   POST /media-service/api/media/uploads/<uploadId>/complete HTTP/1.1
   Authorization: Bearer <액세스 토큰>
   ```

   완료 `200`의 `data`는 기존 상세 응답과 같은 `READY` 상태, `mediaId`, `fileUrl` 등을 반환합니다. 완료 결과 보존 기간에는 같은 세션으로 재요청하면 같은 `mediaId`를 받습니다. 본문 없는 `202`는 처리 중이므로 같은 완료 요청을 다시 확인합니다. S3 또는 완료 응답을 잃었거나 S3가 이미 존재하는 키를 거절하면 파일을 다시 보내기 전에 같은 완료 요청으로 확인합니다. 후보 객체가 확인되지 않을 때만, 만료 여부를 확인한 뒤 같은 세션으로 전송을 다시 시도합니다.

| API 응답 | 의미 |
| --- | --- |
| `400 INVALID_UPLOAD_INPUT`, `400 INVALID_MEDIA_TYPE`, `400 DIRECT_UPLOAD_SIZE_MISMATCH` | 잘못된 입력·실제 형식 또는 신청 크기와 검증한 바이트 수의 불일치입니다. |
| `401 UNAUTHORIZED`, `404 NOT_FOUND` | 인증이 필요하거나 세션이 없거나 요청자 소유가 아닙니다. |
| `409 IDEMPOTENCY_CONFLICT`, `409 DIRECT_UPLOAD_NOT_READY` | 같은 요청 키의 입력이 다르거나 후보 파일이 아직 확인되지 않았습니다. |
| `410 DIRECT_UPLOAD_EXPIRED` | 세션의 처리 또는 결과 확인 기간이 지났습니다. |
| `413 FILE_TOO_LARGE`, `415 UNSUPPORTED_MEDIA_TYPE` | 크기 제한 또는 지원 형식 제한에 걸렸습니다. |
| `503 STORAGE_UNAVAILABLE`, `503 STORAGE_REJECTED` | 신규 시작이 중지됐거나 저장소·DB의 상태를 확인할 수 없거나 저장소가 쓰기를 거절했습니다. 완료가 불명확하면 같은 세션으로 확인합니다. |

### 직접 업로드 배포와 정리

| 환경 변수 | 기본값과 용도 |
| --- | --- |
| `MEDIA_DIRECT_UPLOAD_ENABLED` | `false`. `true`일 때 시작·완료 API를 엽니다. |
| `MEDIA_DIRECT_UPLOAD_ACCEPT_NEW` | `true`. 기능을 켠 상태에서 `false`로 바꾸면 시작 요청은 `503 STORAGE_UNAVAILABLE`이고 이미 확보한 `uploadId`로 완료를 계속 확인할 수 있습니다. |
| `MEDIA_DIRECT_UPLOAD_URL_LIFETIME`, `MEDIA_DIRECT_UPLOAD_SESSION_LIFETIME` | 각각 `5m`, `30m`. URL 수명은 세션 수명과 7일을 넘길 수 없습니다. |
| `MEDIA_DIRECT_UPLOAD_COMPLETION_LEASE`, `MEDIA_DIRECT_UPLOAD_RESULT_LIFETIME` | 각각 `5m`, `24h`. 완료 호출 간 작업권과, 완료 결과 확인 또는 만료된 세션의 기존 준비 작업 복구에 사용하는 기간입니다. |

V8 적용을 확인한 뒤 [V9](#mysql-마이그레이션)를 적용하고 기능을 켭니다. 철회할 때는 `MEDIA_DIRECT_UPLOAD_ENABLED=true` 상태를 유지하고 `MEDIA_DIRECT_UPLOAD_ACCEPT_NEW=false`부터 적용합니다. 시작 응답을 이미 받은 호출자는 완료를 확인할 수 있습니다. V9 테이블, S3 객체, 기존 `AWS_S3_PREFIX`는 철회 시 보존합니다.

`AWS_S3_PREFIX`가 있으면 두 경로 모두 그 뒤에 붙입니다. 브라우저는 서명된 `direct-upload-candidates/{uploadId}`에만 씁니다. 서버가 후보를 읽어 검증한 스냅샷을 조건부 PUT으로 `direct-upload-final/{uploadId}`에 저장합니다. 최종 키는 서버만 쓰며, 검증한 크기와 전체 SHA-256을 기존 업로드 작업에 남깁니다. 아직 검증하지 않은 후보는 기존 업로드 재검사 대상에 넣지 않습니다.

S3 수명주기 규칙은 접두사를 포함한 `direct-upload-candidates/`에만 적용합니다. 후보 객체 만료는 세션 수명, URL 만료 전에 시작한 전송이 끝날 수 있는 시간, 진행 중인 검증·완료 작업권을 포함한 최대 사용 시간보다 길게 정합니다. 버전 관리 버킷은 후보의 이전 버전도 정리 대상으로 설정합니다. 확정 경로와 기존 업로드 경로는 후보 정리 규칙에서 제외합니다. DB 세션 행은 애플리케이션이 자동 삭제하지 않습니다. 별도 정리 시 진행 중 작업권과 `expires_at + 결과 수명`의 기존 준비 작업 복구, `completed_at + 결과 수명`의 결과 재조회 기간을 모두 보존합니다. 실패한 요청 키의 재사용 시점도 세션 보존 정책과 함께 결정합니다.

2026-12-03 개발 S3 사전검증에서 정확한 길이와 10,000,000바이트 PUT `200`, 길이 불일치와 한 바이트 초과 `403`, 같은 후보·최종 키의 재전송 `412`, 최종 바이트·전체 SHA-256 일치와 테스트 객체 정리를 확인했습니다. 개발 SSO 역할은 없는 후보 키에서 `404 NoSuchKey`를 확인했고, 버킷 CORS와 수명주기 설정 조회 권한은 각각 거절됐습니다. 팀 개발 EC2의 앱 역할에서 같은 부재 응답을 확인해야 후보 미확인을 `409 DIRECT_UPLOAD_NOT_READY`로 구분할 수 있습니다. 실제 브라우저 CORS, 후보 만료 규칙의 적용, 팀 개발 EC2·Gateway·Auth 경유 종단 간 검증은 남아 있습니다. Next.js 연결은 후속 작업입니다.

## 게시글 첨부 연결 내부 API

게시판 서비스는 작성자 권한을 확인한 뒤 완료된 `POST_ATTACHMENT` 파일의 연결을 요청합니다. Gateway 경유 연동에서 사용할 경로는 `POST /media-service/api/internal/posts/{postId}/attachments`이며, 미디어 수신 경로는 `POST /api/internal/posts/{postId}/attachments`입니다. `postId`, `mediaId`, `uploaderId`에는 표준 UUID 문자열이 필요합니다. 미디어가 `uploaderId`와 실제 업로더의 일치를 확인합니다.

Gateway가 미디어에 전달하는 요청 예시입니다.

```http
POST /api/internal/posts/11111111-1111-4111-8111-111111111111/attachments HTTP/1.1
Content-Type: application/json
X-Internal-Token: <Gateway 발급 게시판 서비스 JWT>

{"mediaId":"22222222-2222-4222-8222-222222222222","uploaderId":"33333333-3333-4333-8333-333333333333"}
```

미디어는 `X-Internal-Token`의 서명을 기존 `MEDIA_INTERNAL_TOKEN_SECRET`으로 검증합니다. 필요한 클레임은 `iss=gateway`, `sub=board-service`, 단일 `aud=["media-service"]`, 문자열 `scope=post-attachments:link`, UUID 형식의 `jti`, 초 단위 정수 `iat`와 `exp`입니다. 수명은 최대 60초이고 `accountId` 클레임은 허용하지 않습니다. 외부 사용자용 Bearer 토큰으로는 이 API를 호출할 수 없습니다.

| 응답 | 의미 |
| --- | --- |
| `204 No Content` | 최초 연결 또는 동일한 글·파일·업로더로 재요청한 경우입니다. 두 경우 모두 본문이 없고 연결 행은 하나입니다. |
| `400` | 필수 입력이 없거나 UUID 또는 JSON 형식이 잘못됐습니다. |
| `401` | 서비스 토큰이 없거나 유효하지 않습니다. |
| `403` | 토큰의 호출자 또는 첨부 연결 권한이 일치하지 않습니다. |
| `404 NOT_FOUND` | 연결할 수 있는 파일을 찾지 못했습니다. 파일이 없거나 다른 사용자의 파일이거나 이미 포기된 경우, 게시글용으로 완료된 파일이 아닌 경우가 포함됩니다. |
| `409 MEDIA_IN_USE` | 파일에 다른 연결이 있어 기존 연결을 보존합니다. |
| `503` | 인증 구성이 준비되지 않았거나 저장소를 사용할 수 없습니다. 인증이 준비되지 않으면 연결 쓰기 전에 종료합니다. |

응답을 받지 못한 게시판은 같은 글·파일·업로더로 다시 요청할 수 있습니다. 미디어는 연결을 기록하고, 글 공개는 게시판이 `204`를 확인한 뒤 처리합니다. 실제 연동에는 Gateway의 게시판 인증 및 서비스 토큰 발급과 게시판 호출 구현이 필요합니다.

## 상세·파일 조회와 미연결 파일 포기

아래 경로는 미디어 서비스 기준입니다. Gateway에서는 각 경로 앞에 `/media-service`를 붙입니다.

| 요청 | 성공 | 거절 또는 장애 |
| --- | --- | --- |
| `GET /api/media/{mediaId}` | `200`과 업로드와 같은 상세 정보, `Cache-Control: no-store` | 없는 파일, 포기·삭제된 파일, 권한 없는 요청은 `404 NOT_FOUND` |
| `GET /api/media/{mediaId}/file` | `200`과 파일 바이트, 검증된 MIME, 안전하게 인코딩한 inline 파일명 | 상세와 같은 권한 검사. S3 객체 부재는 404, 전송 시작 전 저장소 장애는 `503 STORAGE_UNAVAILABLE` |
| `DELETE /api/media/{mediaId}` | 업로더의 미연결 파일 포기 및 동일 요청의 반복은 본문 없는 `204` | 미인증 401, 타인·부재 404, 본인 소유의 연결 파일은 `409 MEDIA_IN_USE` |

조회는 내부 신원 헤더 둘과 Authorization 헤더가 모두 없을 때 비회원으로 처리합니다. 누락·중복·검증 실패한 내부 신원 또는 외부 Bearer만 직접 전달한 요청은 401입니다. 미연결 파일은 업로더만 읽을 수 있습니다. 포기는 UTC 포기 시각을 한 번 기록하며 이후 조회와 새 연결을 차단합니다. 실제 S3 삭제와 `deleted_at` 기록은 후속 정리 작업에서 처리합니다.

연결된 게시글 첨부는 상세·파일 요청마다 게시글 ID, 미디어 ID, 요청자로 현재 권한을 확인합니다. 게시판의 서비스 간 권한 조회는 연동이 필요하며, 현재 기본 구성은 게시글 첨부 조회에 `503 MEDIA_ACCESS_UNAVAILABLE`을 반환합니다. 권한 구현이 허용한 공개 파일은 비회원도 볼 수 있고, 비공개 파일은 허용된 회원만 볼 수 있습니다. 명시적 거절·지원하지 않는 연결은 404입니다. 게시판의 연결 요청은 [게시글 첨부 연결 내부 API](#게시글-첨부-연결-내부-api)를 사용합니다.

파일 응답은 공개일 때 `Cache-Control: no-cache`, 비공개일 때 `private, no-cache`와 미디어 UUID 기반 ETag를 사용합니다. `If-None-Match`가 일치해도 현재 읽기 권한을 확인하고 저장 객체를 연 뒤에만 304를 반환합니다. MP4의 Range 요청은 전체 파일을 200으로 반환합니다. 스트림은 정상 종료와 전송 실패 모두 닫고, 이미 전송을 시작한 뒤의 장애는 전송 중단으로 기록합니다.

### Swagger UI 및 Gateway 검증

팀 Compose에서 미디어는 기본 설정으로 `/api/docs`에 OpenAPI JSON을 제공합니다. [로컬 Gateway Swagger UI](http://localhost:8080/swagger-ui/index.html?urls.primaryName=media-service)에서 `media-service`를 선택하면 Gateway가 `/media-service/api/docs`에서 문서를 불러옵니다. `Authorize`에서 Bearer 토큰을 입력할 수 있습니다.

미디어 서버 자체의 Swagger UI(`/swagger-ui/index.html`)는 `dev` 프로필에서 활성화됩니다. OpenAPI는 `MEDIA_GATEWAY_BASE_URL`에 `/media-service`를 붙여 API 요청 주소를 구성합니다. 기본 Gateway 주소는 `http://localhost:8080`입니다. 미디어 서버의 UI에서 다른 출처의 Gateway로 요청하는 경우에는 개발 환경에 교차 출처 허용 설정이 필요합니다.

미디어를 Eureka에 등록하지 않으려면 `MEDIA_EUREKA_ENABLED`를 생략하거나 `false`로 설정합니다. 이 변수를 빈 값으로 설정하면 기동에 실패합니다. `MEDIA_EUREKA_ENABLED=true`로 실행하면 `media-service`를 등록합니다. `EUREKA_SERVER_URL`의 기본값은 `http://localhost:8761/eureka/`이며 팀 환경에서는 Gateway가 조회하는 Eureka 주소를 주입합니다. 필요하면 `eureka.instance.hostname`을 지정하거나 `eureka.instance.prefer-ip-address=true`와 `eureka.instance.ip-address`로 IP를 지정해 Gateway가 접근할 수 있는 주소를 등록합니다. 등록한 주소와 포트는 Eureka의 `MEDIA-SERVICE` 항목에서 확인합니다.

현재 Gateway `main`은 외부 토큰을 공유 HMAC 키로 검증하지만 Auth `dev`는 RS256/JWKS 계약을 사용합니다. 현재 Gateway의 내부 토큰에는 미디어가 요구하는 발급자와 대상이 없고, 기본 미디어 라우트는 비활성 상태입니다. 팀 Gateway의 미디어 라우트와 Auth 연동 설정을 반영한 뒤 다음 순서로 실제 연동을 검증합니다.

1. 테스트 계정으로 Auth에 로그인해 외부 토큰을 받습니다. Gateway가 합의된 RS256 서명과 발급자·대상·만료를 검증하고, 클라이언트가 제공한 내부 헤더를 교체하도록 연결합니다.
2. Gateway와 미디어에 같은 내부 서명용 키를 주입하고 계정과 발급자·대상이 들어간 내부 토큰을 전달합니다. 미디어 라우트를 열고 `/media-service` 접두사를 제거합니다. `lb://media-service`를 사용하려면 미디어의 Eureka 등록을 먼저 구성·확인합니다.
3. Gateway의 `POST /media-service/api/media`에 로그인 Bearer 토큰, 파일, 용도, 요청 키를 보내 `201 READY`와 업로더를 확인합니다. 같은 요청을 다시 보내 공개 ID가 같고 S3 객체가 하나인지 확인합니다.
4. 같은 계정으로 Location과 fileUrl을 열고 파일 바이트와 캐시 헤더를 확인합니다. 다른 계정은 미연결 파일의 두 GET 모두 404여야 합니다. 본인이 DELETE를 두 번 보내 각각 204를 받은 뒤 이전 URL의 404를 확인합니다.
5. 게시판 연동이 준비되면 별도의 파일을 실제 글에 연결하고 비회원 공개 조회, 숨김·삭제 직후 같은 ETag와 이전 URL로 다시 조회했을 때의 차단, 연결 파일 포기 시 409를 확인합니다. 팀 Eureka에 미디어가 등록되고 Gateway의 미디어 라우트가 적용된 것을 확인한 뒤, 실제 Auth 토큰으로 Swagger의 Execute를 실행해 Gateway 경유를 검증합니다.

이슈 #59의 서비스 기동과 API·MySQL·S3 연동 검증은 개발 서버에서만 수행합니다. 기존 [CI 자동 검사](.github/workflows/ci.yml)는 워크플로에서 확인할 수 있습니다.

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
| `STORAGE_REJECTED` | 저장소의 PUT 거절이 확인된 작업입니다. 객체 관찰을 건너뜁니다. |
| `JOB_NOT_FOUND`, `OBJECT_ABSENT` | 조회 시점에 작업 행이나 객체를 관찰하지 못했습니다. DB 커밋이나 PUT이 지연될 수 있으므로 같은 UUID를 다시 확인합니다. |
| `MISSING_EXPECTED_METADATA`, `MISSING_OBJECT_METADATA`, `METADATA_MISMATCH` | 기존 행이나 S3 응답에 검증 정보가 없거나 일치하지 않아 완료를 보류합니다. |
| `OBSERVATION_FAILED`, `COMPLETION_CONFLICT`, `COMPLETION_FAILED` | S3 조회 실패, 완료 조건 충돌, DB 완료 실패를 각각 나타냅니다. 예외가 있는 경우 `getFailure()`로 원인을 확인하고 같은 UUID로 재시도합니다. |

`RecoverUploadJobUseCase.recoverPreparedUploadJobs(GetPreparedUploadJobsRequestDto)`는 기준 시각 이하의 `PREPARED` 기록을 수정 시각과 작업 UUID의 DB 바이트 순서로 한 페이지 처리합니다. 페이지 크기는 1~100입니다. 다음 페이지에는 같은 기준 시각과 결과의 `getNextCursor()`를 전달하고, 빈 페이지에서 순회를 마칩니다. 순회 중 새로 기록됐거나 변경됐거나 아직 보류인 작업은 다음 순회에서 다시 확인합니다.

### 업로드 자동 재검사

스케줄러는 기본 비활성화입니다. 아래 V7과 V8을 수동 적용한 뒤 미디어 인스턴스 한 곳에서 `MEDIA_UPLOAD_RECOVERY_ENABLED=true`로 활성화합니다. 중지할 때는 `false`로 바꾸고 재시작합니다. V7 테이블에 저장된 검사 위치는 재활성화할 때 재사용합니다.

| 환경 변수 | 기본값 | 동작 |
| --- | --- | --- |
| `MEDIA_UPLOAD_RECOVERY_ENABLED` | `false` | 자동 재검사 활성화 |
| `MEDIA_UPLOAD_RECOVERY_FIXED_DELAY` | `1m` | 한 번의 실행이 끝난 뒤 다음 실행까지 대기하는 시간. 최소 `1ms` |
| `MEDIA_UPLOAD_RECOVERY_PAGE_SIZE` | `20` | 한 번에 읽는 후보 수. 허용 범위는 1~100 |
| `MEDIA_UPLOAD_RECOVERY_GRACE_PERIOD` | `1m` | `0ms` 이상. 새 순회는 시작 시각에서 이 시간을 뺀 기준 시각 이하의 작업을 확인합니다. 활성화한 서비스가 시작될 때 계산한 UTC 기준 시각은 MySQL `DATETIME(6)` 범위에 있어야 합니다. |

자동 재검사는 S3 객체를 관찰해 확인된 작업의 내부 완료를 기록합니다. 사용자는 동일한 `Idempotency-Key`로 업로드를 재시도해 공개 미디어 ID를 받습니다. 페이지 조회에 실패하면 같은 위치에서 다시 시작하고, 개별 객체가 보류된 경우에는 다음 순회에서 다시 확인합니다. 보류 사유는 최근 자동 재검사 시각과 함께 작업별로 저장합니다. 사유 저장이 실패해도 기존 재검사와 검사 위치 갱신은 이어집니다. 실제 AWS 및 팀 Auth·Gateway 경유 연동은 별도로 확인합니다.

내부 읽기 포트는 객체 키로 S3 파일을 스트림으로 반환합니다. 호출자는 읽기 완료·중단·실패 시 스트림을 닫아야 하며, 완료 전 닫으면 남은 다운로드를 중단합니다. 요청 중 객체 부재와 저장소 장애는 구분하고, 스트림을 받은 뒤 읽기 오류는 IOException으로 전달합니다. 공개 파일 HTTP 경로는 공통 접근 판정 후 이 스트림을 엽니다.

### 장기 보류 업로드 운영 조회

미디어 서비스 운영 담당자는 V8의 읽기 전용 DB 뷰로 하루 한 번 장기 보류 작업을 확인합니다. 최초 준비 시각부터 UTC 기준으로 24시간 이상 지난 `PREPARED` 작업이 표시되며, `COMPLETED`가 되면 이후 조회에서 빠집니다. 조회는 DB에서 수행하며 HTTP 경로는 제공하지 않습니다.

뷰에 `SELECT` 권한을 받은 운영 계정으로 대상 DB에 접속해 실행합니다. 조회 세션의 시간대는 숫자로 된 UTC 오프셋이어야 하므로 먼저 `+00:00`을 설정합니다. 정상 조회의 0건과 접속·권한·SQL 오류를 구분해 기록합니다.

```sql
SET SESSION time_zone = '+00:00';
SELECT job_uuid, created_at, last_rechecked_at, reason
FROM long_pending_upload_job
ORDER BY created_at, job_uuid
LIMIT 100;
```

결과에는 작업 UUID, 최초 준비 시각, 최근 자동 재검사 시작 시각, 사유만 표시합니다. 자동 재검사 기록이 없으면 `last_rechecked_at`은 `NULL`입니다. 조사 내용은 작업 UUID로 묶습니다.

| 사유 | 확인할 내용 |
| --- | --- |
| `NOT_OBSERVED` | 저장된 재검사 결과가 없습니다. 스케줄러 활성화 여부와 최근 처리 로그를 확인합니다. |
| `STORAGE_REJECTED` | 저장소의 PUT 거절이 확인된 작업입니다. 업로드 거절 건으로 분류합니다. |
| `OBJECT_ABSENT`, `MISSING_EXPECTED_METADATA`, `MISSING_OBJECT_METADATA`, `METADATA_MISMATCH`, `OBSERVATION_FAILED` | 객체가 없거나, 검증 정보가 없거나 일치하지 않거나, S3 조회가 실패한 경우입니다. 원인을 저장소 담당과 확인합니다. |
| `COMPLETION_CONFLICT`, `COMPLETION_FAILED` | 완료 조건 충돌 또는 DB 완료 처리 실패입니다. 미디어 서비스 담당자가 같은 작업 UUID의 재검사 결과를 확인합니다. |

## MySQL 마이그레이션

마이그레이션은 수동입니다. 빈 DB에서는 V1부터 V9까지 순서대로 적용하고 기존 DB에서는 아직 적용하지 않은 마이그레이션을 순서대로 적용합니다. 저장소 루트의 MySQL 클라이언트에서 대상 DB를 선택합니다. V8과 V9는 아래 배치 명령으로 적용합니다.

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

V4까지 적용된 DB에는 V5를 적용합니다. V5는 업로드 요청 키와 저장 거절을 기록하고, 완료 작업에 공개 미디어를 연결합니다. V5 이전 작업의 요청 키는 NULL입니다. 배포 초기화 SQL로 만든 `media`가 있으면 기존 테이블을 갱신하며 미디어 ID·공개 UUID·객체 키 바이트와 `media_attachment` 외래 키를 보존합니다. 기존 미디어의 업로드 작업 UUID와 사용처는 둘 다 NULL로 유지합니다. 파일명 컬럼은 기존 문자열을 보존하면서 4바이트 유니코드를 저장할 수 있도록 `utf8mb4`로 변환합니다.

V5 실행 전 마이그레이션 대상 DB를 선택하고 이전 버전의 DB 쓰기를 중지합니다. 스크립트는 테이블 구조를 확인하고, 기존 객체 키가 1024바이트를 넘거나 UTF-8로 읽을 때 바이트가 달라지는 경우 또는 기존 파일 크기가 양수가 아닌 경우 변경을 중단합니다. `v5_preflight_error`와 SQL 오류를 확인해 원인을 해결한 후 진행합니다.

```sql
source src/main/resources/db/migration/V5__publish_media.sql;
```

MySQL에서는 각 DDL 문이 개별 커밋됩니다. 이전 V5가 `upload_job` 변경 뒤에 중단된 DB에도 이 스크립트로 미디어 변경을 이어 적용할 수 있습니다. 이미 V5가 완료된 DB의 재실행은 변경 없이 끝납니다. SQL 오류가 없고 `SHOW CREATE TABLE upload_job;`과 `SHOW CREATE TABLE media;`에서 V5의 컬럼과 제약을 확인한 후 V6로 진행합니다. 첫 `COMPLETED` 행이 생긴 뒤에는 V4 이전 버전이 그 상태를 읽을 수 없습니다. 완료 쓰기를 중단해야 할 경우에는 두 상태를 읽을 수 있는 버전을 유지합니다.

첨부 쓰기를 중지한 상태에서 V6를 적용합니다. `chk_attachment_target`은 `target_type`으로 정확히 `PROFILE`, `POST`, `PET`, `CONSULTATION` 네 값을 허용합니다. 소문자 등 허용되지 않은 값, 한 미디어의 다중 연결, 비활성 상태이거나 인식할 수 없는 정의의 동명 CHECK가 발견되면 DDL을 실행하기 전에 중단합니다. 기존 행과 제약은 보존됩니다. `v6_preflight_error`와 SQL 오류를 확인하고 해당 행이나 제약을 담당자와 검토합니다.

```sql
source src/main/resources/db/migration/V6__media_access.sql;
SHOW CREATE TABLE media_attachment;
SHOW CREATE TABLE media;
```

V6는 신규 테이블과 제약이 누락된 기존 테이블에 바이너리 비교 CHECK를 추가합니다. 공통 원본의 네 값 IN 조건은 같은 이름의 바이너리 비교 조건으로 교체하며, 이미 같은 바이너리 비교를 수행하는 CHECK는 보존합니다. 위 `SHOW CREATE TABLE` 결과에서 `chk_attachment_target`이 바이너리로 변환한 대상 값과 네 대문자 값을 비교하고 `NOT ENFORCED` 표시가 없는지 확인합니다. `uk_attachment_media`가 `media_id` 한 컬럼의 UNIQUE이고 `media.abandoned_at`이 NULL을 허용하는 DATETIME(6)이면 신버전을 시작합니다. 격리 DB에서는 위 `mysqlTest --rerun`으로 마이그레이션과 연결·포기 경쟁을 검사합니다.

자동 재검사를 활성화하기 전에 V7을 적용하고 `id = 1`인 체크포인트 행이 있는지 확인합니다. 최초 적용 직후에는 `version`이 `0`이고 기준 시각과 커서가 `NULL`입니다. 이전 버전으로 롤백할 때 체크포인트 테이블은 보존할 수 있습니다.

```sql
source src/main/resources/db/migration/V7__upload_recovery_checkpoint.sql;
SELECT id, version, cutoff_at, cursor_updated_at, cursor_job_uuid
FROM upload_recovery_checkpoint WHERE id = 1;
```

V8을 적용하기 전에 `performance_schema`가 활성화되어 있고 `sysdate-is-now`가 비활성화되어 있는지 전용 배포 세션에서 확인합니다. 아래 두 결과가 모두 `1`이어야 합니다. 뷰는 세션의 UTC 오프셋을 읽고, 세션 시각이 실제 서버 시각보다 앞서는 경우에는 서버 시각으로 24시간 경계를 제한합니다.

```sql
SET SESSION time_zone = '+00:00';
SELECT @@performance_schema = 1 AND EXISTS (
    SELECT 1 FROM performance_schema.session_variables
    WHERE VARIABLE_NAME = 'time_zone' AND VARIABLE_VALUE = '+00:00'
) AS session_zone_available;
SET SESSION timestamp = 1704067200;
SELECT SYSDATE(6) > UTC_TIMESTAMP(6) AS independent_server_clock;
SET SESSION timestamp = DEFAULT;
```

V8을 실행하는 배포 DB 계정이 뷰의 `DEFINER`가 됩니다. 배포 이후에도 유지할 계정을 사용하고, 스키마 변경·뷰 생성 및 교체 권한과 `upload_job`, `performance_schema.session_variables`의 `SELECT` 권한을 부여합니다. 첫 SQL 오류에 멈추도록 MySQL 배치 모드에서 `--force` 없이 실행합니다. 예시의 로그인 경로와 대상 DB는 운영 환경 값으로 바꿉니다.

```powershell
Get-Content -Raw src/main/resources/db/migration/V8__long_pending_upload_observation.sql |
    mysql --login-path=media-migration --batch --database=svc_media
```

테이블 변경이 끝난 뒤 뷰 생성에서 실패하면 오류 원인을 해결하고 같은 배포 계정으로 V8을 다시 실행합니다. 테이블을 변경한 SQL과 함께 기록한 컬럼 표식을 확인해 이미 반영된 변경을 건너뜁니다. `SHOW CREATE VIEW long_pending_upload_job`으로 의도한 `DEFINER`를 확인하고 배포 후에도 해당 계정과 조회 권한을 유지합니다.

운영 담당자 계정을 준비한 뒤 아래처럼 이 뷰의 `SELECT`만 부여합니다. 예시의 스키마와 계정은 운영 환경 값으로 바꿉니다. 운영 계정으로 [장기 보류 업로드 운영 조회](#장기-보류-업로드-운영-조회)가 정상 실행되는지 확인한 뒤 스케줄러를 활성화합니다.

```sql
GRANT SELECT ON svc_media.long_pending_upload_job TO 'media_ops'@'ops_host';
```

V8 적용을 확인한 뒤 직접 업로드를 활성화하기 전에 V9를 적용합니다. 배치 모드에서 `--force` 없이 실행하고, `SHOW CREATE TABLE direct_upload_session;`에서 `upload_uuid` 기본 키, `(uploader_uuid, idempotency_key)` 유일 제약과 크기·만료·작업권·종료 상태 CHECK를 확인합니다. V9는 세션 테이블을 추가하며 기존 업로드·미디어 행은 그대로 사용합니다. 앱의 DB 계정에는 세션 테이블의 조회·삽입·갱신 권한이 필요합니다.

```powershell
Get-Content -Raw src/main/resources/db/migration/V9__create_direct_upload_session.sql |
    mysql --login-path=media-migration --batch --database=svc_media
```

V1에서 생성한 행은 파일명·MIME·크기가 모두 NULL입니다. V4 이전 행의 SHA-256도 NULL입니다. 시간은 UTC 기준이며 마이크로초 정밀도를 사용합니다.

## 테스트 코드 개발 참고

기존 테스트 코드를 유지보수할 때 참고하는 Gradle 명령입니다. 실행 환경은 아래의 격리 조건을 따릅니다.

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

`check`에도 위 서식 검사가 포함됩니다. Spotless는 [Eclipse 프로필](gradle/quality/format/eclipse-formatter.xml)로 들여쓰기와 줄바꿈을 맞추고 import를 정리합니다. [Checkstyle 규칙](gradle/quality/checkstyle/checkstyle.xml)이 보고한 120자 초과, 탭, 와일드카드 import, 중괄호 누락은 파일과 줄을 확인해 수정합니다. 파일은 UTF-8(BOM 없음)과 LF로 저장해야 하며, Git은 Java 체크아웃에도 LF를 적용합니다.

현재 적용된 줄 길이 예외는 0건입니다. 나눌 수 없는 URL이나 외부 계약값에 예외가 필요하면 [Checkstyle 예외 목록](gradle/quality/checkstyle/suppressions.xml)에 파일 하나를 특정하는 경로 정규식(`^`·`$` 사용)과 정확한 줄 번호 하나를 지정합니다. 검사 클래스는 `checks="^com\.puppycrawl\.tools\.checkstyle\.checks\.sizes\.LineLengthCheck$"`로 제한합니다. 값과 줄을 나눌 수 없는 이유를 주석에 적고, 앞뒤 줄의 길이 위반이 계속 검출되는지 확인합니다.

실제 MySQL 통합 테스트는 일반 `test`에서 제외되며 별도로 실행합니다. 테스트는 접속한 서버에 임의 이름의 `media_test_...` 데이터베이스를 생성하고 마이그레이션과 데이터 접근을 검증한 뒤 삭제합니다. **애플리케이션 데이터가 없는 격리된 테스트 전용 MySQL 서버**를 사용하세요. 테스트 연결 계정에는 임시 DB의 생성·삭제와 데이터·스키마 변경 권한, `performance_schema.session_variables` 조회 권한, 뷰 조회용 임시 계정의 생성·삭제 및 뷰 `SELECT` 부여 권한이 필요합니다. 강제 종료 시 임시 DB나 계정이 남을 수 있습니다.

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

`mysqlTest`는 Spring Boot 4 애플리케이션과 격리 MySQL을 사용합니다. V1 행을 만든 뒤 V2~V5를 적용해 기존 행과 조회 순서가 보존되는지 확인합니다. 실제 MySQL과 S3 출력 포트 대역을 연결해 DB 커밋 순서, 완료 갱신 경쟁, 완료 커밋 롤백과 응답 유실을 검사합니다. V8에서는 24시간 경계, 관찰 결과 저장 경쟁, 완료 건 제외와 운영 계정의 권한을 검사합니다. 결과는 `build/reports/tests/mysqlTest/index.html`에서 확인합니다. 필수 환경 변수 누락이나 연결·권한 오류가 발생하면 테스트는 실패합니다.

`MEDIA_TEST_S3_ENDPOINT`는 별도 프로세스로 띄운 테스트 전용 S3Mock의 `http://127.0.0.1:<포트>` 주소입니다. 조합 검사는 이 주소에 임시 버킷을 만들고 실제 격리 MySQL과 함께 업로드·복구를 실행합니다. 주소를 비워 두면 조합 검사만 건너뜁니다. `s3MockTest`는 자체 S3Mock을 실행합니다.
