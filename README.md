# KJM-media-service

미디어 V1은 파일을 검사하고 S3에 저장한 뒤 MySQL에 미디어를 등록합니다. 인증된 요청에는 공개 `mediaId`를 반환합니다. 직접 업로드의 시작·완료 상태는 `direct_upload_session`에 저장하고, 상세·파일 조회와 첨부는 `media`를 기준으로 처리합니다.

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

요청 키는 업로더별로 비교합니다. 영문 대·소문자, 숫자, 점, 밑줄, 하이픈으로 1~128자까지 허용하고 대·소문자를 구분합니다. 같은 키에 용도, 파일명, 검증된 형식·크기와 SHA-256이 일치하면 `media`에 등록된 공개 ID를 반환합니다. 등록이 확인된 동일 요청은 새 S3 PUT 없이 종료합니다.

| 응답 | 의미 |
| --- | --- |
| `400 INVALID_UPLOAD_INPUT`, `400 INVALID_MEDIA_TYPE` | 요청 입력이나 파일 형식이 올바르지 않습니다. |
| `401 UNAUTHORIZED` | 검증 가능한 내부 토큰과 일치하는 계정 헤더가 필요합니다. |
| `409 IDEMPOTENCY_CONFLICT` | 같은 업로더의 요청 키가 다른 입력에 이미 사용됐습니다. |
| `413 FILE_TOO_LARGE`, `415 UNSUPPORTED_MEDIA_TYPE` | 요청 또는 파일의 크기 제한을 초과했거나 지원하지 않는 미디어 형식입니다. |
| `503 STORAGE_UNAVAILABLE` | 저장 결과를 확인할 수 없습니다. 같은 키로 등록된 미디어를 확인할 수 있습니다. |
| `503 STORAGE_REJECTED` | 저장소가 요청의 PUT을 거절했습니다. |

## S3 직접 업로드

직접 업로드는 `POST_ATTACHMENT`, `MEMBER_PROFILE`, `PET_PROFILE`의 JPEG·PNG·WebP 한 장(1~10,000,000바이트)을 지원합니다. 프로필 사진의 신규 발급에는 단일 저장과 해당 사용처 발급 설정이 필요합니다. 기존 세션은 저장된 사용처와 경로로 완료합니다. 시작·완료는 기존 미디어 인증을 사용하고 파일 본문은 S3에 직접 보냅니다. Gateway에서는 아래 경로를 사용합니다. 미디어에 직접 요청할 때는 `/media-service` 접두사를 빼고 검증 가능한 내부 계정·토큰 헤더를 사용합니다.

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

직접 업로드는 새 세션마다 한 번 저장을 사용합니다. 자동 정리는 별도로 활성화합니다. 배포 전 실제 역할로 덮어쓰기와 삭제 후 재생성 방지, 완료 파일 보호를 확인합니다.

| 환경 변수 | 기본값과 용도 |
| --- | --- |
| `MEDIA_DIRECT_UPLOAD_ENABLED` | `false`. `true`일 때 시작·완료 API를 엽니다. |
| `MEDIA_DIRECT_UPLOAD_ACCEPT_NEW` | `true`. `false`면 신규 세션 생성은 `503 STORAGE_UNAVAILABLE`입니다. 유효한 기존 세션은 같은 `Idempotency-Key`로 URL을 다시 받고 기존 `uploadId`로 완료할 수 있습니다. |
| `MEDIA_DIRECT_UPLOAD_CLEANUP_ENABLED` | `false`. `true`일 때 한 번 저장 방식의 미완료 세션을 정리합니다. 활성화 전에 `MEDIA_DIRECT_UPLOAD_CLEANUP_TRANSFER_GRACE`, `MEDIA_DIRECT_UPLOAD_CLEANUP_RECHECK_DELAY`, `MEDIA_DIRECT_UPLOAD_CLEANUP_FIXED_DELAY`로 전송 유예, 늦은 PUT 재확인, 정리 실행 간격을 설정합니다. |
| `MEDIA_DIRECT_UPLOAD_URL_LIFETIME`, `MEDIA_DIRECT_UPLOAD_SESSION_LIFETIME` | 각각 `5m`, `30m`. URL 수명은 세션 수명과 7일을 넘길 수 없습니다. |
| `MEDIA_DIRECT_UPLOAD_COMPLETION_LEASE`, `MEDIA_DIRECT_UPLOAD_RESULT_LIFETIME` | 각각 `5m`, `24h`. 완료 호출 간 처리권과 완료 결과를 다시 확인할 수 있는 기간입니다. |

[MySQL 마이그레이션](#mysql-마이그레이션)과 [#63 증분 SQL](#63-한-번-저장-증분-적용)을 끝내고 앱을 배포합니다. 새 세션 생성을 중지하려면 `MEDIA_DIRECT_UPLOAD_ENABLED=true`, `MEDIA_DIRECT_UPLOAD_ACCEPT_NEW=false` 상태에서 기존 요청 키의 재발급과 기존 `uploadId`의 완료를 확인합니다.

브라우저는 `AWS_S3_PREFIX` 아래 세션에 기록된 `direct-upload-objects/{uploadId}`에 한 번 조건부 PUT을 합니다. 서버는 같은 키의 사진을 읽고 검사한 뒤 미디어 등록과 세션 완료를 한 DB 트랜잭션으로 처리합니다. 완료 응답을 잃으면 같은 `uploadId`로 다시 요청해 동일한 `mediaId`와 조회 주소를 받습니다. 이전 방식으로 완료한 사진도 DB에 등록된 기존 키와 주소로 조회합니다.

이전 방식의 미완료 세션으로 재발급이나 완료를 요청하면 `410 DIRECT_UPLOAD_EXPIRED`를 반환합니다.

완료된 사진이 저장된 경로는 S3 자동 만료에서 제외합니다. 자동 정리는 만료와 전송 유예가 지난 뒤 완료 처리권과 미디어 참조를 DB에서 확인하고 세션의 청소 권한을 확보한 경우만 삭제합니다. S3 삭제가 실패하면 10·30·60초 뒤 재시도하고 최종 실패를 기록합니다. 삭제 후에는 늦게 도착한 전송을 다시 확인합니다.

제거 버전을 배포하기 직전에 모든 인스턴스에서 새 업로드를 한 번 저장으로 발급하고, 구 방식으로 재발급·완료 가능한 세션과 진행 중인 작업이 각각 0건인지 확인합니다. `dev`와 `main` 머지는 각각 개발·운영 자동 배포를 시작하므로 이 확인은 머지 전에 끝냅니다. 배포 환경의 `IMAGE_TAG`가 고정돼 있으면 제거 버전의 이미지를 가리키는지 확인합니다. 이전 이미지로 롤백할 때는 당시 배포 정의와 단일 저장 발급 설정도 함께 복원합니다. 새 업로드·완료 재요청과 기존 사진 조회를 배포 후 확인합니다.

2026-12-03 개발 S3 사전검증에서 정확한 길이와 10,000,000바이트 PUT `200`, 길이 불일치와 한 바이트 초과 `403`, 같은 후보·최종 키의 재전송 `412`, 최종 바이트·전체 SHA-256 일치와 테스트 객체 정리를 확인했습니다. 개발 SSO 역할은 없는 후보 키에서 `404 NoSuchKey`를 확인했고, 버킷 CORS와 수명주기 설정 조회 권한은 각각 거절됐습니다. 팀 개발 EC2의 앱 역할에서 같은 부재 응답을 확인해야 후보 미확인을 `409 DIRECT_UPLOAD_NOT_READY`로 구분할 수 있습니다. 실제 브라우저 CORS, 후보 만료 규칙의 적용, 팀 개발 EC2·Gateway·Auth 경유 종단 간 검증은 남아 있습니다. Next.js 연결은 후속 작업입니다.

## 반려동물 프로필 사진

기존 미디어 DB에 `05-direct-upload-usage.sql`을 적용한 상태에서 `deploy/sql/media-v1/08-pet-profile-upload-usage.sql`을 적용합니다. 기존 컬럼을 그대로 사용하며 PET_PROFILE 단일 저장 세션을 허용합니다. 08은 재실행할 수 있습니다. 이미 08을 적용한 DB에서 구 제약을 기준으로 검사하는 05를 다시 실행하지 않습니다.

1. 개발 배포에서는 `MEDIA_DIRECT_UPLOAD_PET_PROFILE_ENABLED=false`를 유지합니다. 기존 회원 사진 발급 설정은 그대로 둡니다.
2. [Pet #73](https://github.com/louie-kury/JYJ-pet-service/issues/73)의 내부 API와 모든 Media 인스턴스를 배포합니다. 두 컨테이너에 같은 환경의 키가 주입됐는지 확인하고, Pet→Media와 Media→Pet 양방향 내부 API 인증을 검증합니다.
3. 두 서비스가 준비되면 `MEDIA_DIRECT_UPLOAD_ENABLED=true`와 `MEDIA_DIRECT_UPLOAD_PET_PROFILE_ENABLED=true`로 개발 배포합니다. 사진 등록·교체·제거와 이전 URL 차단까지 검증한 후 운영에서도 같은 순서로 적용합니다.

Pet과 Media의 직접 호출은 양쪽에 별도 주입한 `PET_MEDIA_JWT_SECRET`을 사용합니다. Media의 `PET_SERVICE_URL` 기본값은 `http://pet-service:8080`입니다. Media는 파일 응답 전에 Pet의 현재 사진과 조회자의 소유권을 확인합니다. 권한 확인 실패 시 사진을 제공하지 않습니다.

## 회원 프로필 사진

운영 반영 전 대상 미디어 DB에서 SQL 04를 검증한 뒤 `deploy/sql/media-v1/05-direct-upload-usage.sql`과 `06-member-profile-photo.sql`을 순서대로 적용합니다. 기존 세션은 게시글 사용처로 유지됩니다. `06-member-profile-photo.sql`은 현재 회원 사진 상태와 중복 판정용 이벤트 수신 기록을 같은 테이블에 저장합니다. 모든 인스턴스가 새 스키마와 프로필 업로드 세션을 처리할 수 있을 때 `media.direct-upload.member-profile-enabled=true`로 신규 프로필 발급을 시작합니다. 게시글 단일 저장 설정은 #63의 전환 절차를 따릅니다. 프로필 세션 발급 뒤 이전 서버 버전으로 돌아가야 한다면 먼저 신규 발급을 끄고 기존 프로필 세션을 모두 소진해야 합니다.

`media.member-profile.consumer-enabled=true`이면 기존 Kafka 설정으로 두 토픽을 구독합니다. 운영에서는 `MEDIA_MEMBER_PROFILE_CONSUMER_ENABLED`와 `SPRING_KAFKA_BOOTSTRAP_SERVERS`를 확인합니다. 소비와 신규 발급(`MEDIA_DIRECT_UPLOAD_MEMBER_PROFILE_ENABLED`)은 각각 기본 비활성입니다. 각 그룹은 저장된 오프셋이 없으면 보존된 첫 이벤트부터 읽습니다. 회원별 파티션이 유지되도록 파티션 변경·토픽 재생성 전에는 소비 상태 전환 계획을 세웁니다.

- `member.profile.v1`의 현재 사진 스냅샷으로 접근을 판정합니다. 상태가 없거나 `member.profile.withdrawn`이 반영된 회원의 사진은 제공하지 않습니다. 탈퇴 시 현재 원본을 보관합니다.
- `member.photo.v1`의 `member.photo.released`는 회원 ID인 메시지 키와 `aggregateUuid`가 일치해야 합니다. `eventId`의 UUID 형식을 확인하고 `payload.attachmentId`가 해당 회원의 프로필 연결이면 `payload.releasedAt`을 기록합니다. 재전송해도 최초 기록 시각을 유지합니다.
- Kafka 반영 전에는 이전 사진에 접근할 수 있습니다. 해제 이벤트로 접근이 차단된 뒤 같은 연결에 PUT을 다시 보내도 차단은 유지됩니다. 해당 사진을 현재 사진으로 지정한 프로필 스냅샷의 오프셋이 재연결 시 기록한 차단 기준보다 높고, 스냅샷의 `occurredAt`이 해제 시각 `releasedAt`보다 늦어야 접근이 복구됩니다. 발생 시각이 없거나 해제 시각과 같아도 차단을 유지합니다. 같은 연결에 PUT이 반복되면 재시도와 재연결을 구분할 수 없어 자동 삭제를 보류합니다.

회원 서비스에서 `member.photo.v1` 토픽을 미리 준비한 뒤 Media 소비를 활성화합니다. Media의 해제 리스너는 토픽 자동 생성을 비활성화합니다(`allow.auto.create.topics=false`).

회원 서비스는 Eureka의 `media-service`에 직접 `PUT /api/internal/member-profiles/{accountId}/photos/{mediaId}`를 호출합니다. 같은 경로의 GET은 PUT 응답을 받지 못했을 때 연결 결과를 확인하는 데 사용합니다. 두 요청 모두 회원 서비스가 `MEMBER_MEDIA_JWT_SECRET`의 UTF-8 바이트로 HMAC 서명한 JWT를 `X-Internal-Token`에 보냅니다. 미디어는 `iss=member-service`, `sub=member-service`, `aud=["media-service"]`, `scope=profile-photos:manage`와 필수 `iat`, `exp`, UUID 형식의 `jti`를 검증하고 최대 60초의 수명만 허용합니다. dev·prod 모두 64바이트 전용 공유 키로 HS512를 사용합니다. 환경변수 값은 UTF-8 바이트 그대로 사용합니다. 기존 Gateway·게시판 인증 키는 별도입니다. PUT과 GET 성공 시 모두 200과 응답의 `data`에 기존 `MediaRef` 필드와 `attachmentId`를 반환합니다. 기존 회원 사진에 연결 ID가 없으면 GET으로 조회합니다. 부적합·미연결 참조는 404, 다른 대상에 연결된 경우에는 409를 반환합니다. 회원 PATCH 응답 유실 시에는 프론트가 기존 본인 프로필 GET을 호출합니다. 연결 후 회원 저장에 실패한 후보는 수동 재시도를 위해 유지됩니다. 후보의 장기 회수는 후속 정리 작업에서 다룹니다.

## 게시글 첨부 연결 내부 API

게시판 서비스는 작성자 권한을 확인한 뒤 완료된 `POST_ATTACHMENT` 파일의 연결을 요청합니다. Gateway 경유 연동에서 사용할 경로는 `POST /media-service/api/internal/posts/{postId}/attachments`이며, 미디어 수신 경로는 `POST /api/internal/posts/{postId}/attachments`입니다. `postId`, `mediaId`, `uploaderId`에는 표준 UUID 문자열이 필요합니다. 미디어가 `uploaderId`와 실제 업로더의 일치를 확인합니다.

Gateway가 미디어에 전달하는 요청 예시입니다.

```http
POST /api/internal/posts/11111111-1111-4111-8111-111111111111/attachments HTTP/1.1
Content-Type: application/json
X-Internal-Token: <Gateway 발급 게시판 서비스 JWT>
Idempotency-Key: 44444444-4444-4444-8444-444444444444

{"mediaId":"22222222-2222-4222-8222-222222222222","uploaderId":"33333333-3333-4333-8333-333333333333"}
```

미디어는 `X-Internal-Token`의 서명을 기존 `MEDIA_INTERNAL_TOKEN_SECRET`으로 검증합니다. 필요한 클레임은 `iss=gateway`, `sub=board-service`, 단일 `aud=["media-service"]`, 문자열 `scope=post-attachments:link`, UUID 형식의 `jti`, 초 단위 정수 `iat`와 `exp`입니다. 수명은 최대 60초이고 `accountId` 클레임은 허용하지 않습니다. 외부 사용자용 Bearer 토큰으로는 이 API를 호출할 수 없습니다.

| 응답 | 의미 |
| --- | --- |
| `204 No Content` | 최초 연결 또는 동일한 글·파일·업로더로 재요청한 경우입니다. 두 경우 모두 본문이 없고 연결 행은 하나입니다. |
| `400 INVALID_UPLOAD_INPUT` | 필수 입력·UUID·JSON이 잘못되었거나 게시글 첨부 5개 제한을 초과했습니다. |
| `401` | 서비스 토큰이 없거나 유효하지 않습니다. |
| `403` | 토큰의 호출자 또는 첨부 연결 권한이 일치하지 않습니다. |
| `404 NOT_FOUND` | 연결할 수 있는 파일을 찾지 못했습니다. 파일이 없거나 다른 사용자의 파일이거나 이미 포기된 경우, 게시글용으로 완료된 파일이 아닌 경우가 포함됩니다. |
| `409 IDEMPOTENCY_CONFLICT` | 같은 작업 키를 다른 작업 종류·게시글·입력값에 사용했습니다. |
| `409 MEDIA_IN_USE` | 파일에 다른 연결이 있어 기존 연결을 보존합니다. |
| `503` | 인증 구성이 준비되지 않았거나 저장소를 사용할 수 없습니다. 인증이 준비되지 않으면 연결 쓰기 전에 종료합니다. |

게시판은 게시글별 저장 순서로 LINK(단건 추가), REPLACE(목록 변경), RETAIN(보관)을 전송합니다. 각 작업의 `Idempotency-Key`는 영문·숫자·점·밑줄·하이픈 1~128자이며 세 경로에서 공유합니다. Media는 작업 종류·게시글·입력 UUID와 목록 순서를 비교합니다. 같은 키와 입력이면 최초 결과를 재현합니다. HTTP 바인딩에 실패하면 작업을 기록하기 전에 거절합니다.

- 게시판은 204를 완료로 처리하고 통신 오류·5xx에는 같은 키와 입력으로 재시도합니다. 오류 응답의 `code`와 상태를 함께 확인합니다. `400 INVALID_UPLOAD_INPUT`, `404 NOT_FOUND`, `409 MEDIA_IN_USE`는 미적용 실패로 종료합니다. 인증 오류·키 충돌·알 수 없는 응답은 보류합니다.
- Media는 단건 추가(LINK) 시 게시글을 잠근 뒤 기존 첨부 수를 확인합니다. 목록 변경(REPLACE) 시에는 서비스에서 게시글 잠금을 얻기 전에 요청 목록이 5개 이하인지 검증합니다. 작업 결과와 첨부 변경은 같은 트랜잭션에서 기록합니다. 구버전의 키 없는 호출은 허용하지만 작업 결과 재현과 게시글 해제 사진 자동 삭제는 지원하지 않습니다.

### 최종 목록 동기화

`PUT /api/internal/posts/{postId}/attachments`는 단건 POST와 같은 서비스 토큰을 사용합니다. `uploaderId`와 `mediaIds`가 필요합니다. 예를 들어 `{"uploaderId":"33333333-3333-4333-8333-333333333333","mediaIds":["22222222-2222-4222-8222-222222222222"]}`를 보냅니다. `mediaIds`는 최종 순서로 최대 5개를 받으며, 누락·null·중복·잘못된 UUID·5개 초과는 `400 INVALID_UPLOAD_INPUT`입니다. 기존 단건 POST의 계약은 유지합니다.

미디어는 기존 연결과 요청 미디어의 소유권을 확인한 뒤 추가·해제·정렬을 한 트랜잭션에 반영합니다. 성공은 본문 없는 204이며, 실패하면 기존 연결과 순서가 유지됩니다. 빈 배열은 마지막 사진까지 모두 해제하는 일반 수정입니다. 해제한 사진은 조회와 재연결에서 제외되며 해제 시각은 Media가 기록합니다.

게시글 소프트 삭제 시 게시판은 즉시 글 접근을 차단하고 선행 첨부 작업을 처리한 뒤 같은 서비스 토큰으로 `PUT /api/internal/posts/{postId}/attachments/retention`을 보냅니다. Media는 보관 후 기존 첨부를 유지하고 새 첨부 변경을 거절합니다. 보관 전 성공한 작업을 같은 키와 내용으로 재전송하면 기존 204를 반환합니다.

## 게시글 첨부 목록

`GET /api/media/attachments?targetType=POST&targetUuid={uuid1},{uuid2}`에 게시글 UUID 1~50개를 쉼표로 구분해 전달합니다. 다른 대상 유형, 빈 목록, 잘못된 UUID, 50개 초과는 `400 INVALID_UPLOAD_INPUT`입니다.

#91의 삭제 게시글 조회 차단을 위해 #84의 게시글 공개 여부 검사를 함께 적용합니다. 삭제·포기되지 않은 게시글용 첨부 중 게시판에서 공개가 확인된 글의 `targetUuid`, `mediaId`, `sortOrder`를 반환합니다. 첨부가 있는 글마다 게시판을 한 번 조회하고, 게시판이 `404`를 반환한 글은 제외합니다. 장애나 시간 초과로 공개 여부를 확인할 수 없으면 전체 조회를 `503 MEDIA_ACCESS_UNAVAILABLE`로 처리합니다.

저장된 정렬값을 사용하며 정렬값이 비어 있거나 같은 경우 첨부 ID를 기준으로 삼습니다. 결과가 없으면 `200`과 `{"data":[]}`를 반환합니다.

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

## MySQL 마이그레이션

대상은 기존 `media`, `media_attachment`, `outbox`가 있는 개발 `svc_media`입니다. 스크립트가 `direct_upload_session`을 추가하고 쿼리에 필요한 컬럼·제약을 기존 테이블에 적용합니다. [이전 V1~V9 SQL](src/main/resources/db/migration)은 이전 배포 이력과 테스트에 사용합니다.

### 적용 전 확인

1. 팀이 승인한 개발 DB 호스트·포트, 서버 버전, 접속 계정과 배포 대상이 일치하는지 확인합니다. 기존 MySQL 클라이언트 실행 환경에서 승인된 평소 접속·TLS 설정을 사용합니다.
2. 미디어·첨부·outbox에 쓰는 프로세스를 중지하고 실행 중인 쓰기가 끝났는지 확인합니다. 기존 데이터와 DDL의 백업을 만들고 별도 환경에서 복원할 수 있는지 확인합니다. 사전·사후 결과는 같은 쓰기 중지 구간에서 비교합니다.
3. `media-migration`은 개발 DB의 마이그레이션 권한이 있는 MySQL 로그인 경로입니다. 계정에는 대상 테이블의 `CREATE`, `ALTER`, `INSERT`, 세션 테이블의 `REFERENCES`, 사용처 갱신과 검증에 필요한 `UPDATE`, `SELECT` 권한이 필요합니다. [MySQL 테이블 변경 권한](https://dev.mysql.com/doc/refman/8.4/en/alter-table.html) · [MySQL 외래 키 권한](https://dev.mysql.com/doc/refman/8.4/en/create-table-foreign-keys.html)

   로그인 경로 이름이 다르면 명령의 값을 바꿉니다. 아직 설정하지 않았다면 아래의 호스트·포트·계정을 팀 값으로 바꾸고 비밀번호는 화면의 프롬프트에 입력합니다.

   ```powershell
   mysql_config_editor set --login-path=media-migration `
       --host=DEV_DB_HOST --port=3306 --user=DEV_DB_MIGRATION_USER --password
   if ($LASTEXITCODE -ne 0) { throw '마이그레이션 로그인 경로를 확인하세요.' }
   ```

### 적용 절차

저장소 루트에서 PowerShell 7로 아래 블록을 순서대로 실행합니다. 각 블록의 결과를 확인한 뒤 다음 단계로 진행합니다. 적용 배치는 `--force` 없이 실행해 SQL 오류에서 멈추도록 합니다.

1. [01-preflight.sql](deploy/sql/media-v1/01-preflight.sql)로 적용 전 테이블·DDL·권한과 행 보존 기준을 조회합니다.

   ```powershell
   Get-Content -LiteralPath deploy/sql/media-v1/01-preflight.sql -Raw -Encoding utf8 |
       mysql --login-path=media-migration --database=svc_media --default-character-set=utf8mb4 --batch
   if ($LASTEXITCODE -ne 0) { throw '마이그레이션 사전 조회에 실패했습니다.' }
   ```

   최초 적용은 세 테이블만 있을 때 진행합니다. `media_with_multiple_attachments`, `attachments_without_media`, `unsafe_object_keys`, `noncanonical_attachment_targets`가 모두 `0`이어야 합니다. 소문자 `post`처럼 표준 표기와 다른 첨부가 있으면 DB 담당자와 원래 대상을 확인한 뒤 다시 검사합니다. 각 테이블의 `row_count`와 `row_checksum`을 기록합니다. 테이블이나 DDL이 예상과 다르면 적용을 멈추고 같은 DB에 이전 변경이 있었는지 확인합니다.

2. 마이그레이션 계정으로 [02-apply.sql](deploy/sql/media-v1/02-apply.sql)을 실행합니다.

   ```powershell
   Get-Content -LiteralPath deploy/sql/media-v1/02-apply.sql -Raw -Encoding utf8 |
       mysql --login-path=media-migration --database=svc_media --default-character-set=utf8mb4 --batch --show-warnings
   if ($LASTEXITCODE -ne 0) { throw 'V1 SQL 적용을 중단했습니다. 직전 preflight_error와 SQL 오류를 확인하세요.' }
   ```

   적용 연결의 `SQL_SAFE_UPDATES`가 `1`이면 스크립트는 DDL 실행 전에 중단합니다. MySQL 클라이언트 옵션 파일에서 켰다면 이 배치에만 `--skip-safe-updates`를 지정합니다. Workbench 등에서는 마이그레이션을 실행할 연결에서 `SET SESSION SQL_SAFE_UPDATES = 0`을 실행한 뒤 같은 연결에서 적용합니다. [MySQL Safe Updates](https://dev.mysql.com/doc/refman/8.4/en/mysql-tips.html)

   MySQL은 DDL 문별로 커밋합니다. 중간 오류 후에는 실제 DDL과 직전 성공 문장을 확인합니다. 이전 스크립트에서 마지막 갱신이 `1175`로 실패한 경우에도 이 확인을 먼저 합니다. 스크립트가 인식하는 중간 상태로 확인돼 원인을 해결했다면 쓰기를 중지한 상태에서 같은 파일로 이어 적용하고 사후 검사를 실행합니다. 예상 밖 상태에서는 복원 절차를 검토합니다.

3. [03-verify.sql](deploy/sql/media-v1/03-verify.sql)로 적용 상태를 조회합니다.

   ```powershell
   Get-Content -LiteralPath deploy/sql/media-v1/03-verify.sql -Raw -Encoding utf8 |
       mysql --login-path=media-migration --database=svc_media --default-character-set=utf8mb4 --batch
   if ($LASTEXITCODE -ne 0) { throw '마이그레이션 사후 조회에 실패했습니다.' }
   ```

   - 테이블이 `media`, `media_attachment`, `outbox`, `direct_upload_session`이며, 기존 세 테이블의 `row_count`와 `row_checksum`이 적용 전과 일치하는지 확인합니다.
   - `direct_upload_session.upload_uuid` PK, `(uploader_uuid, idempotency_key)` UNIQUE, 크기·만료·처리권·종료 상태 CHECK 4개의 `ENFORCED=YES`를 확인합니다. `media.direct_upload_uuid`의 UNIQUE/FK, multipart 요청 키 UNIQUE, `media_attachment.media_id`의 FK/UNIQUE도 확인합니다.
   - `inconsistent_session_links`, `attachments_without_media`, `noncanonical_attachment_targets`, `unclassified_post_attachments`는 모두 `0`이어야 합니다. 기존 `POST` 첨부의 확인 가능한 미디어는 `POST_ATTACHMENT`로 채웁니다. `legacy_media_without_usage`는 용도를 확정할 수 없어 원래 데이터가 보존된 행 수입니다. 이 행은 용도를 확인할 때까지 조회·첨부에 사용할 수 없습니다.
   - 미디어의 실제 DB 계정으로 접속해 `SHOW GRANTS`를 따로 확인합니다. 서비스는 세션에 `SELECT`, `INSERT`, `UPDATE`, `media`에 `SELECT`, `INSERT`, `UPDATE`, `media_attachment`에 `SELECT`, `INSERT`를 사용합니다. 쓰기를 재개하기 전에 승인된 V1 앱의 기동과 읽기를 확인하고, 쓰기를 재개한 뒤 같은 요청의 결과 ID와 기존 파일·첨부를 기능 테스트합니다.

### #63 한 번 저장 증분 적용

앱 배포 전에 기존 V1 DB에 [04-direct-upload-single-write.sql](deploy/sql/media-v1/04-direct-upload-single-write.sql)을 먼저 적용합니다. 처음 구성하는 DB라면 V1 기본 SQL 적용과 사후 확인을 마친 뒤 04를 적용합니다. 04는 네 테이블을 유지하며 `direct_upload_session`에 파일 키와 정리 상태·인덱스를 추가합니다. 이전 방식으로 발급한 세션의 파일 키는 NULL로 남습니다. 이미 완료된 사진은 미디어 행의 기존 키로 조회합니다. 적용 뒤 세션의 키 UNIQUE와 정리 제약·인덱스, 기존 세션 및 미디어 참조를 확인합니다. 02는 기존 V1 형식을 검사하므로 04를 적용한 DB에는 02를 다시 실행하지 않습니다.

### #91 게시글 첨부 정렬 증분 적용

기존 V1 DB에서 [07-post-attachment-order.sql](deploy/sql/media-v1/07-post-attachment-order.sql)을 앱 배포 전에 적용합니다. 이 증분은 `media_attachment.sort_order`와 InnoDB의 `post_attachment_lock`을 추가하며, 정렬값이 비어 있는 기존 POST 첨부에만 첨부 ID를 채웁니다. 재실행할 수 있으며 이미 설정된 순서는 유지됩니다. 적용 후 두 구조와 기존 정렬을 확인합니다.

### #106 사진 보관 및 정리 증분 적용

자동 배포가 시작되는 main 머지 전에 V1 DB의 기존 증분(회원 상태 06, 게시글 잠금 07 포함)을 확인하고 다음 SQL을 순서대로 적용합니다.

1. [09-post-photo-retention.sql](deploy/sql/media-v1/09-post-photo-retention.sql) — 게시글 보관 여부
2. [10-photo-cleanup.sql](deploy/sql/media-v1/10-photo-cleanup.sql) — 해제 근거와 배치 실행권
3. [11-post-attachment-operation.sql](deploy/sql/media-v1/11-post-attachment-operation.sql) — 게시판 작업 키와 처리 결과
4. [12-member-photo-release.sql](deploy/sql/media-v1/12-member-photo-release.sql) — 회원 사진 연결 재사용 여부(`media_attachment.member_reused`)와 접근 차단 기준 오프셋(`media_photo_cleanup.blocked_profile_offset`)

`SHOW GRANTS`로 기존 권한 외에 `media_attachment`의 UPDATE·DELETE와 `post_attachment_lock`, `media_photo_cleanup`, `post_attachment_operation`의 SELECT·INSERT·UPDATE를 확인합니다. 모든 Media 인스턴스를 전환한 뒤 회원·반려동물 내부 PUT·GET의 `data.attachmentId` 응답을 확인합니다. 게시판 워커 전환 전 Gateway의 작업 키 전달, 구버전 워커 중지, 기존 빈 목록 PUT의 대기·진행·처리 내역과 보관 대상을 대조합니다.

`media.photo-cleanup.enabled`는 기본 비활성입니다. 신규 명시적 포기, 키가 있는 게시글 목록 해제, 회원 해제 기록이 있는 JPEG·PNG·WebP만 각 확정 시각부터 24시간 후 정리합니다. 기존 포기 기록·미연결 방치 파일·MP4는 제외합니다. 회원 사진은 탈퇴하지 않은 회원의 스냅샷에서 현재 사진이 아님을 확인하고 재사용되지 않은 연결만 선점 시 해제합니다.

활성화 전 구버전 회원 PUT과 미반영 이벤트, 신고 증거 보관 조건, 버킷 버전 관리와 `s3:GetBucketVersioning`을 포함한 S3 권한을 확인하고 별도 승인을 받습니다. 배치는 선점 시 삭제 조건을 다시 확인합니다. 버전 관리가 활성화 또는 중지된 버킷이나 버전 ID가 있는 객체는 삭제를 보류합니다. S3 삭제 또는 객체 부재 확인 후에만 `deleted_at`을 기록하고 실패하면 5분 실행권 만료 후 재시도합니다.

## 테스트 코드 개발 참고

기존 테스트 코드를 유지보수할 때 참고하는 Gradle 명령입니다. 실행 환경은 아래의 격리 조건을 따릅니다.

```powershell
.\gradlew.bat test
```

이 명령은 파일 검사·저장·읽기, 실패 처리와 완료 확인, 루프백 HTTP 통신 및 ArchUnit 구조 규칙을 검사합니다. AWS SDK 저장·조회·키 충돌 검사는 격리된 Spring Boot 3 실행 환경의 테스트 전용 S3Mock을 사용합니다. `check`와 `build`도 이 테스트들을 포함합니다. 별도 S3 서버나 실제 AWS 자격 증명은 필요하지 않습니다. 일반 테스트 결과는 `build/reports/tests/test/index.html`에서, S3Mock 테스트 결과는 `build/reports/tests/s3MockTest/index.html`에서 확인합니다.

테스트를 환경별로 확인할 때는 다음 명령을 사용합니다.

| 명령 | 실행 범위 |
| --- | --- |
| `.\gradlew.bat test -x s3MockTest` | 단위·구조 검사와 전용 서버가 필요 없는 통합 검사. 실제 시그니처 판별, Spring Bean 조립, 루프백 HTTP 통신을 포함합니다. |
| `.\gradlew.bat test --tests '*ArchitectureConventionTest' -x s3MockTest` | 미디어 구조 검사와 허용·위반 예제만 실행합니다. |
| `.\gradlew.bat s3MockTest` | S3Mock과 AWS SDK를 연결하는 저장·읽기 통합 검사와 S3 읽기의 루프백 HTTP·입력 검증 7건 |
| `.\gradlew.bat mysqlTest --rerun` | 격리 MySQL에서 미디어 V1 전환과 과거 마이그레이션 경로를 검사합니다. |

각 태스크의 JUnit XML은 `build/test-results/<태스크명>/TEST-*.xml`에 생성됩니다.

`ArchitectureConventionTest`는 운영 클래스에서 `com.louiekury.media.<업무 모듈>.<계층>`의 계층이 `application`, `domain`, `adapter` 중 하나인 패키지를 찾아 새 업무 모듈도 자동으로 확인합니다. 루트의 `global`, `config`, `shared`, `domain`은 공통 패키지로 취급합니다. 모듈 간 참조는 상대 모듈의 공개 입력 포트와 그 시그니처에서 사용하는 공개 애플리케이션 모델을 통해 연결합니다.

Java 서식은 `src/main/java`와 `src/test/java`에 적용합니다. `.\gradlew.bat spotlessApply`로 서식을 적용한 뒤 다음 명령으로 변경 없이 검사합니다.

```powershell
.\gradlew.bat spotlessCheck checkstyleMain checkstyleTest checkJavaFileEncoding
```

`check`에도 위 서식 검사가 포함됩니다. Spotless는 [Eclipse 프로필](gradle/quality/format/eclipse-formatter.xml)로 들여쓰기와 줄바꿈을 맞추고 import를 정리합니다. [Checkstyle 규칙](gradle/quality/checkstyle/checkstyle.xml)이 보고한 120자 초과, 탭, 와일드카드 import, 중괄호 누락은 파일과 줄을 확인해 수정합니다. 파일은 UTF-8(BOM 없음)과 LF로 저장해야 하며, Git은 Java 체크아웃에도 LF를 적용합니다.

현재 적용된 줄 길이 예외는 0건입니다. 나눌 수 없는 URL이나 외부 계약값에 예외가 필요하면 [Checkstyle 예외 목록](gradle/quality/checkstyle/suppressions.xml)에 파일 하나를 특정하는 경로 정규식(`^`·`$` 사용)과 정확한 줄 번호 하나를 지정합니다. 검사 클래스는 `checks="^com\.puppycrawl\.tools\.checkstyle\.checks\.sizes\.LineLengthCheck$"`로 제한합니다. 값과 줄을 나눌 수 없는 이유를 주석에 적고, 앞뒤 줄의 길이 위반이 계속 검출되는지 확인합니다.

실제 MySQL 통합 테스트는 일반 `test`에서 제외되며 별도로 실행합니다. 테스트는 접속한 서버에 임의 이름의 `media_v1_...` 또는 `media_test_...` 데이터베이스를 생성하고 마이그레이션과 데이터 접근을 검증한 뒤 삭제합니다. **애플리케이션 데이터가 없는 격리된 테스트 전용 MySQL 서버**를 사용하세요. 테스트 연결 계정에는 임시 DB의 생성·삭제와 데이터·스키마 변경 권한, `performance_schema.session_variables` 조회 권한, 뷰 조회용 임시 계정의 생성·삭제 및 뷰 `SELECT` 부여 권한이 필요합니다. 강제 종료 시 임시 DB나 계정이 남을 수 있습니다.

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
    .\gradlew.bat mysqlTest --rerun
} finally {
    $env:MEDIA_TEST_JDBC_URL = $previousMediaTestUrl
    $env:MEDIA_TEST_DB_USER = $previousMediaTestUser
    $env:MEDIA_TEST_DB_PASSWORD = $previousMediaTestPassword
    Remove-Variable secureMediaTestPassword, mediaTestCredential -ErrorAction SilentlyContinue
}
```

`mysqlTest`는 격리 MySQL에서 팀 초기 스키마의 데이터 보존, V1 이관 재실행, 스키마 제약, 완료 갱신 경합과 실패 후 조회를 확인합니다. 기존 마이그레이션 검사는 과거 경로를 대상으로 합니다. 결과는 `build/reports/tests/mysqlTest/index.html`에서 확인합니다. 필수 환경 변수 누락이나 연결·권한 오류가 발생하면 테스트는 실패합니다.
