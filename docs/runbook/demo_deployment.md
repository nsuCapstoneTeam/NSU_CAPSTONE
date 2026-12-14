# 시연 서버 배포 요구사항과 리허설 계획

12-12 시연 서버에 무엇을 갖춰야 하는지, 12-11 리허설을 무엇이 되면 시작하는지 정리한다. **2026-12-03 기준, 시연 서버에서 확인한 항목은 하나도 없다.**

- 이 문서는 NSU-129가 모은 요구사항 목록이다. 설정·적용은 NSU-151·NSU-152, 확인은 NSU-152·NSU-153이 한다(2026-12-02 지휘 세션 전달).
- 값과 이유의 원본은 링크한 ADR·계약·README다. 이 문서와 다르면 원본을 따른다.
- 비밀 값, PortOne 상점·채널·키 값, 가상 등록부 값, 실제 메일 주소는 이 문서에 적지 않는다.
- 확인한 항목은 "결과" 칸에 날짜와 근거 링크를 적는다.

## 1. 관문 두 개와 지금 상태

| 관문 | 지나려면 | 2026-12-03 상태(B의 시드·가입 화면은 2026-12-05) |
|---|---|---|
| A. 서버를 팀 밖에서 접속할 수 있게 엶 | §4 공개 시작 조건 전부. 주소를 알렸는지는 상관없다 | NSU-158 배포 확인 전, NSU-122 화면(NSU-126) 미구현, 배너·약관 화면·처리방침 미구현, 평가 날짜 미정 |
| B. 리허설 시작(12-11) | §3.1 시작 조건 | NSU-127(PR #311)·NSU-128(PR #301)·NSU-89(PR #323)는 `main`에 머지, 시연 서버(NSU-150~152) Todo, 곡 시드와 회차 시드(계정·행사)는 `main`에 있고 시연 서버에서 실행 전, 가입 화면은 PR #339가 약관 동의를 보내게 고쳤고 배포 커밋에서 확인 전(§3.1) |

기준은 주소를 알리는 때가 아니라 접속이 열리는 때다. 주소를 알리지 않아도 접속할 수 있으면 누구나 가입과 테스트 본인확인을 할 수 있다(NSU-158의 필터도 이 둘은 허용한다). 그래서 관문 A를 지나기 전에는 팀 밖의 사람이 접속할 수 없어야 한다.

업로드([music_upload/02](../adr/music_upload/02_music_rights_documents.md) 7절, [04 §2.2](../api/04_music.md)), 아티스트 프로필([09](../api/09_artist_profile.md)), 일정([11](../api/11_artist_schedules.md)), AI 추천 설정(NSU-201 계약 `docs/api/13_ai_recommendation_settings.md`, PR #330) 쓰기 API는 시연 쓰기 차단 필터(NSU-158)가 없는 버전은 외부에서 접속할 수 있는 서버에 배포하지 않는다. 이 필터는 §4의 한 조건이다.

**시연 서버는 2026-12-12부터 12-25까지 14일 동안 누구나 접속하게 연다. 비밀 링크는 쓰지 않는다**(2026-12-03 사용자 결정, 지휘 세션 전달. 원문: "12-12부터 14일간(12-25까지)", "비밀링크 말고 전체 오픈으로 해줘. (구현 안된 부분을 숨기지 마)"). 2026-12-02의 "외부에서 접속할 수 없게 띄운다"는 이 결정으로 바뀌었다. **12-12 09:00까지 §4 공개 시작 조건을 채우지 못하면 서버를 닫아 둔 채 시연하고, 다 채우는 대로 열어 12-25까지 공개한다**(2026-12-03 11:05 사용자 결정, 지휘 세션 전달). 검색창 즉시 추천(NSU-122) 배포도 이 조건에 든다(2026-12-03 11:12 사용자 결정, 지휘 세션 전달. 원문: "필수로"). 곡이 실제로 나와야 배포한 것으로 본다(2026-12-03 11:35 사용자 결정, 지휘 세션 전달). 확인 방법은 §4 "즉시 추천의 배포 기준"에 있다. 팀 목표는 12-10까지 채우는 것이다.

**공개하기 전까지는 팀 밖에서 접속할 수 없게 띄운다.** 첫 배포부터 12-12 09:00까지이고, 조건을 채우지 못했으면 그 뒤에도 그렇다. §2의 "결과" 칸에는 배포한 서버에서만 볼 수 있는 확인이 있고, 그중 D2·S2·S5·S6은 12-11 리허설에서 본다. 80% 알림 확인(§3.2)은 서버 전체 이메일 한도를 잠시 낮추므로 공개한 서버에서 하면 방문자의 이메일 인증이 막힐 수 있다. "접속할 수 없다"는 팀 밖의 사람이 접속할 수 없다는 뜻이다. 접속은 IP 주소나 네트워크 위치가 아니라 팀원만 가진 자격으로 허용한다. 발표장 공용 Wi-Fi에서는 청중과 발표자의 공인 IP가 같을 수 있기 때문이다. 어떤 도구(VPN, 인증하는 터널이나 접근 프록시 등)를 쓸지는 NSU-150~152가 정하고 N5로 확인한다. NSU-150은 nginx 클라이언트 인증서로 정했다([ADR demo_environment/02](../adr/demo_environment/02_aws_demo_infrastructure.md) "팀 전용 접속"). 이 제한은 공개할 때 걷고, 12-25 밤에 접속을 다시 팀만으로 닫는다(누가 걷고 닫는지는 §3.5). 닫은 뒤에는 `/privacy`의 정적 안내 한 페이지만 누구나 볼 수 있게 남긴다(§3.5). NSU-150~152를 12-10까지 끝낼 수 있는지는 강석윤 님에게 확인 중이다. 안 되면 발표자 노트북 로컬 실행을 검토한다.

## 2. 배포 요구사항

"확인" 칸에서 "리허설:" 뒤의 항목은 첫 리허설에서 본다. 본인확인을 마친 계정이나 대본 실행이 필요해서다. "공개 전:" 뒤의 항목은 서버를 외부에 열기 전에 본다. 그 밖의 확인은 배포 직후에 보고, 리허설 시작 조건이다(§3.1).

### 2.1 네트워크·HTTPS·nginx

| # | 요구 | 근거 | 설정 | 확인 | 결과 |
|---|---|---|---|---|---|
| N1 | nginx 한 곳에서 화면과 `/api`를 같은 출처로 낸다. HTTPS, HTTP→HTTPS 전환, HSTS | [ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "공개 시작 조건" | NSU-151 | HTTP 접속이 HTTPS로 바뀌고 HSTS 헤더가 있다 | |
| N2 | `SERVER_FORWARD_HEADERS_STRATEGY=framework`와 [forwarded-headers.conf](../../backend/deploy/nginx/forwarded-headers.conf). 알 수 없는 Host 거절, backend 직접 접근 차단 | [backend README "프록시 IP 신뢰 경계"](../../backend/README.md#프록시-ip-신뢰-경계) | NSU-152 | README의 "배포 전" 확인 전부. 한 항목이라도 미확인이면 공개 가입을 열지 않는다 | |
| N3 | `OAUTH_BINDING_COOKIE_SECURE=true`. OAuth redirect URI와 `OAUTH_FRONTEND_REDIRECT_URI`는 시연 서버 HTTPS 주소 | ADR 00 "공개 시작 조건" | NSU-151·152 | 제공자를 켰으면 `GET /api/v1/auth/oauth/authorization/{provider}`를 브라우저로 열고 제공자 로그인 뒤 돌아온 결과 주소가 시연 서버의 HTTPS 주소인지 본다. 서버 모드 화면에는 OAuth 가입·로그인이 없어(`startOAuth`가 `OAUTH_NOT_READY`) 가입·로그인 완료는 보지 않는다. 켜지 않았으면 해당 없음 | |
| N4 | `/api/`는 `client_max_body_size 1m`, `client_body_timeout 10s`(권장). 곡 업로드 두 경로만 별도 location에서 `37m`과 `proxy_read_timeout 150s`. 곡 저장은 S3에 올리느라 2분까지 걸릴 수 있어, nginx 기본 60초면 `504`로 끊긴 뒤에도 서버가 저장할 수 있다. 프로필 이미지 경로는 `location = /api/v1/me/profile-image`에 `client_max_body_size 11m`(파일 10MiB + multipart 경계)을 두고 `proxy_request_buffering`을 켠 채로 둔다(nginx 기본값. 끄면 본문을 천천히 보내는 요청이 디코딩 자리를 오래 잡는다) | [backend README "요청 본문 크기 상한"](../../backend/README.md#요청-본문-크기-상한-nsu-174), NSU-89 ADR `music_upload/04` §7.1·§12(PR #323), [ADR profile_image/00](../adr/profile_image/00_profile_image_api.md) "배포 때 필요한 것"(NSU-130) | NSU-152 | 토큰 없이 35MiB 파일(요청 상한 36MiB 바로 아래)을 업로드 두 경로에 보내면 앱의 JSON `401`이 온다(nginx HTML `413`이 아니다. `1m`이 남았거나 `10m`처럼 낮게 잡은 설정은 여기서 걸린다). `401` 대신 연결 끊김이나 `502`가 오면 backend의 `server.tomcat.max-swallow-size`(`config/web.properties`의 `40MB`, `music_upload/04` §11.2)가 배포됐는지도 본다. 두 location의 설정에 `proxy_read_timeout 150s`가 있다. 프로필 이미지 경로는 저장소(`PROFILE_IMAGE_STORAGE_ENABLED`)를 켜기 전에 토큰 없이 10MiB 파일을 `PUT`해 앱의 JSON `401`을 확인하고(nginx HTML `413`이면 `11m`이 빠졌다), 설정에 `proxy_request_buffering off`가 없는지 본다. 저장소를 켠 뒤에 시험 계정 토큰으로 10MiB + 1바이트 파일을 `PUT`하면 앱의 `413`(`ProblemDetail` JSON)이 온다. 켜기 전에는 파일을 읽기 전에 `503 PROFILE_IMAGE_UNAVAILABLE`이라 이 확인이 되지 않는다. 아직 실행해 보지 않았다 | |
| N5 | 관문 A를 지나기 전에는 팀원만 가진 자격(VPN, 인증하는 터널이나 접근 프록시, 클라이언트 인증서 등)이 있는 기기만 접속한다. IP 주소나 네트워크 위치만으로 허용하지 않는다. 자격이 있는 발표자는 시연 서버의 HTTPS 호스트 이름으로 접속한다(포트 포워딩으로 주소가 `localhost`가 되면 OAuth redirect, `Secure` 쿠키, 본인확인 창의 동작이 달라질 수 있다). HTTP Basic 인증은 앱의 `Authorization: Bearer`와 같은 헤더를 써서 자격으로 쓰지 않는다. 선택한 방식은 [시연 대본](./demo_script.md)이 쓰는 모든 클라이언트(브라우저, 본인확인 창, 터미널의 `curl`)가 자격을 갖고 지나갈 수 있어야 한다. 한 번 연 서버를 다시 닫은 뒤에는 `/privacy` 주소 하나만 자격 없이 정적 페이지로 낼 수 있어야 한다(§3.5) | 이 문서 §1, [ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "공개 시작 조건" | NSU-151·152 | (1) 발표자와 같은 네트워크에 있는 자격 없는 기기가 시연 서버의 화면과 가입 API에 닿지 않는다. (2) 팀 밖 네트워크(예: 휴대폰 데이터)의 자격 없는 기기도 닿지 않는다. (3) 자격이 있는 발표자 기기는 시연 호스트 이름으로 화면을 연다. (4) 발표자 터미널에서 같은 호스트 이름의 보호된 API를 아무 값의 `Authorization: Bearer` 헤더와 함께 `curl`로 부르면, 접속 도구의 인증 화면이 아니라 앱의 JSON `401`이 온다. 12-12에 아직 팀만 접속하는 상태면 발표장 네트워크에서 다시 본다(§3.3) | |
| N6 | NSU-80(관리자 아티스트 조회)이 배포에 들어가면: 관리자 API는 별도 포트로만 받는다. `ADMIN_SERVER_PORT`(없으면 관리자 API가 닫힌다), `ADMIN_SERVER_ADDRESS`(기본 `127.0.0.1`). 공개 포트와 같거나 범위를 벗어난 값이면 앱이 시작하지 않는다. nginx는 이 포트로 넘기지 않는다. 컨테이너에서 띄우면 주소를 `0.0.0.0`으로 두고, 컨테이너 포트는 호스트 루프백에만 게시한다 | NSU-129 댓글(2026-12-02), [ADR admin_system/00](../adr/admin_system/00_admin_authentication_and_artist_view.md)(PR #322) | NSU-151·152 | 서버 밖에서 관리자 포트에 연결되지 않는다. 공개 포트로 온 `/api/admin/**`는 `404`다 | |
| N7 | SSH는 공개키 인증만 쓰고 비밀번호 로그인을 끈다. 계정은 운영자마다 따로 두고 공유 계정으로 관리자 터널을 열지 않는다. 접속 기록(계정, 출발 IP, 접속·종료 시각)을 1년 이상 보관한다. 초기화와 보관의 관계는 NSU-203이 정한다. 접속 기록은 접속할 때와 끝낼 때 호스트 밖의 접근이 제한된 저장소에도 보낸다. 초기화 때 호스트에 다시 접속하지 않고 마지막 접속까지 사본에 담기 위해서다([초기화 runbook](./demo_reset.md) 4-2단계) | 같은 곳 | NSU-151 | 비밀번호 로그인이 거절된다. 접속 한 번의 기록에 네 값이 남고, 그 접속을 끝내면 호스트 밖 저장소에도 같은 기록이 있다 | |
| N8 | backend의 API 문서는 서버 밖에서 열지 않는다. backend에 환경 변수 `SPRINGDOC_API_DOCS_ENABLED=false`를 둔다. 이 하나로 `/v3/api-docs`, `/v3/api-docs.yaml`, `/scalar`, `/scalar/scalar.js`가 모두 닫힌다(`SCALAR_ENABLED=false`만으로는 JSON·YAML 명세가 남는다). 두지 않으면 JSON 명세와 문서 화면은 로그인 없이, YAML 명세 `/v3/api-docs.yaml`은 로그인한 계정에 열린다. 가입이 열려 있어 방문자도 로그인할 수 있다. nginx에서도 `/v3/api-docs`·`/scalar`로 시작하는 요청을 막는다. 이것은 추가 방어이고 backend의 설정을 대신하지 않는다 | [`SecurityConfig`](../../backend/src/main/java/com/nsu/capstone/identity/config/SecurityConfig.java)의 `shortcut` 주석, NSU-208(2026-12-03 `main` 972bfada를 실제로 띄워 확인) | NSU-152 | 공개 전: N5 자격이 있는 팀 기기(서버 밖)에서 시험 계정의 Access Token을 붙여 시연 호스트의 `/v3/api-docs`, `/v3/api-docs.yaml`, `/scalar`, `/scalar/scalar.js`를 부른다. 어느 것도 API 명세나 문서 화면의 파일을 내지 않는다. 자격 없는 기기는 N5가 먼저 막아 이 확인이 되지 않는다. 그리고 backend를 띄우거나 다시 시작할 때마다(배포, 롤백, 설정을 바꾼 재시작을 가리지 않는다) 서버 안에서 backend의 `server.port`로 `/v3/api-docs`를 토큰 없이 직접 불러 `404`인지 본다. `404`가 아니면 값을 넣어 다시 띄운다. 요청을 따로 연결하는 단계가 있으면 연결하기 전에, 없으면 띄운 직후에 확인하고, `404`를 보기 전에는 그 배포나 재시작을 끝난 것으로 보지 않는다. 띄운 직후에 확인하는 구성에서는 확인 전까지 값이 빠진 backend가 문서를 열 수 있고, 그 사이 밖에서 닿지 않게 하는 것은 위의 nginx 차단이다. nginx가 이 경로를 backend로 넘기지 않거나 막으면 밖의 확인은 환경 변수가 빠져도 통과한다 | |

### 2.2 로그

원본은 [logging/00](../adr/logging/00_structured_logs_and_request_id.md) Decision 9다. NSU-129의 완료 조건 "설정에 넣고 확인 시나리오를 통과한다"는 NSU-152·153의 확인 근거를 연결해 채운다.

| # | 요구 | 설정 | 확인 | 결과 |
|---|---|---|---|---|
| L1 | PostgreSQL `log_error_verbosity=terse`, `log_statement=none` 또는 `ddl`, `log_min_duration_statement=-1`(느린 쿼리 기록이 필요하면 Decision 9의 대안. 켤 때는 기간을 정하고 끝나면 그 로그를 지운다. 운영자가 직접 친 SQL의 리터럴은 남기 때문이다) | NSU-151 | `SHOW`로 세 값 확인 | |
| L2 | nginx 접근 로그는 모든 요청에 `$time_iso8601`, `$request_method`, 쿼리 없는 경로 `$uri`, `$status`, `$upstream_status`, `$request_time`, `$upstream_http_x_request_id`를 남긴다. 쿼리가 담기는 `$request`·`$request_uri`와 `$http_referer`는 넣지 않는다(기본 형식 `combined`에는 `$request`와 `$http_referer`가 있다). nginx 자체 `X-Request-Id`를 더하지 않는다 | NSU-152 | 접근 로그 한 줄에 상태·upstream 상태·처리 시간·요청 ID가 있고 쿼리·Referer가 없다. L3 확인에서 낸 502·504 줄에도 같은 값이 남는다. 응답의 `X-Request-Id`가 하나 | |
| L3 | OAuth 콜백·결과 화면이 거치는 모든 location은 `error_log /dev/null`, 상위 `error_log`는 `error` 이상, 프론트 HTML에 `Referrer-Policy: no-referrer` | NSU-152 | Decision 9의 "확인(시연 서버를 열기 전)" 시나리오 전부. 가짜 `code`·`state`·결과 코드가 nginx 접근·오류 로그에 없다 | |
| L4 | 로그 형식·파일·레벨 변수, 로컬 모드 변수, JVM 디버그 옵션을 두지 않는다. 비밀 값을 `JAVA_TOOL_OPTIONS`·`JDK_JAVA_OPTIONS`·`-D`에 넣지 않는다(목록은 Decision 9) | NSU-152 | 시작 로그에 `로그 보호 장치 확인 완료` INFO 줄이 있다 | |
| L5 | Docker 로그 드라이버(json-file)에 `max-size`·`max-file`을 둔다(예: 10m × 5). 로그에 내부 UUID 접속 기록이 남으므로 보관 범위를 [초기화 runbook](./demo_reset.md)과 맞춘다(NSU-129의 2026-11-18 NSU-146 배포 요구사항 댓글) | NSU-152 | 컨테이너의 로그 설정에 두 값이 있다 | |

### 2.3 데이터 저장소

| # | 요구 | 근거 | 설정 | 확인 | 결과 |
|---|---|---|---|---|---|
| D1 | Redis `maxmemory 256mb`(`REDIS_MAXMEMORY`), `noeviction`. 영속화를 끈다: `--save ''`, `--appendonly no`, 데이터를 남기는 볼륨·자동 백업 없음. 저장소의 `backend/compose.yaml`은 로컬용이라 영속화를 끄지 않는다 | [가입 계약 §1.4](../api/signup-terms-and-send-limits.md), [ADR demo_environment/01](../adr/demo_environment/01_demo_redis_without_persistence.md) | NSU-151 | `CONFIG GET`으로 `maxmemory`, `maxmemory-policy`, `save`(빈 값), `appendonly`(`no`)를 본다. 데이터 폴더에 `dump.rdb`·`appendonlydir`이 없다. 시드를 넣기 전에 backend를 멈추고 영속 확인용 키를 하나 넣은 뒤 Redis를 다시 시작하면 그 키가 없다 | |
| D2 | S3 비공개 버킷과 IAM(`private/ai-samples/`·`private/rights-evidence/`에 `PutObject`·`DeleteObject`, 버킷에 `s3:GetBucketVersioning`, 서류 읽기 권한 없음. 음원 등록(NSU-63 PR-B, PR #335)이 배포에 들어가거나 재생 스위치(S15)를 켜면 `private/ai-samples/`에만 `s3:GetObject`를 더한다. 재생 주소로 받을 때 S3는 서명한 서버 자격 증명의 권한을 보기 때문이다). `MUSIC_STORAGE_ENABLED=true`(기본 `false`), `MUSIC_STORAGE_BUCKET`(켜면 필수, 비면 서버가 시작하지 않는다), `MUSIC_STORAGE_REGION`(기본 `ap-northeast-2`). 자격 증명은 IAM 역할이고 키 환경 변수를 두지 않는다. 버킷의 버전 관리(Versioning)는 켜지 않는다(AWS 기본값). 켜면 서버의 삭제가 삭제 표시만 남기고 파일이 남아, NSU-89 계약 04 §2.4의 "바로 지운다"가 지켜지지 않기 때문이다. `MUSIC_STORAGE_ENABLED=true`면 서버가 시작할 때 버킷의 버전 관리 상태를 조회하고, 상태가 있거나 조회가 실패하면 시작하지 않는다(`music_upload/04` §6, PR #323). **버킷·IAM·비용은 만들기 전에 사람 승인** | NSU-89 ADR `music_upload/04` §6·Consequences(PR #323). `GetObject`는 NSU-63 ADR `recommendation_generation/00`(PR #321)과, 재생은 [ADR recommendation_generation/03](../adr/recommendation_generation/03_event_recommendation_playback.md) D3. 2026-12-03 `main`에는 S3 객체를 읽는 코드가 없다 | NSU-151 | 버킷의 버전 관리를 켠 적이 없다(`GetBucketVersioning` 응답에 `Status`가 없다). 저장소를 켠 서버가 시작한다. 리허설: 3단계 업로드 `201` 뒤 객체가 있다 | |
| D3 | Redis는 backend만 접속한다. 인터넷에 여는 포트를 두지 않고(같은 호스트 안 네트워크나 사설 네트워크·보안 그룹) 비밀번호를 둔다(backend `SPRING_DATA_REDIS_PASSWORD`, 값은 S3처럼 보관). Redis에 컨테이너 재시작 정책을 두지 않는다 | [로그인 토큰 계약](../api/07_auth_tokens.md) 2절, [ADR demo_environment/01](../adr/demo_environment/01_demo_redis_without_persistence.md) | NSU-151 | 서버 밖에서 Redis 포트에 연결되지 않는다. 비밀번호 없이 보낸 `PING`이 `NOAUTH`로 거절된다. 로그인 응답에 Refresh Token이 있다. Redis 프로세스를 멈추면 저절로 다시 뜨지 않는다 | |
| D4 | 초기화를 실행하는 운영자에게 업로드 버킷의 객체·버전 목록 조회(`s3:ListBucket`·`s3:ListBucketVersions`)와 `private/ai-samples/`·`private/rights-evidence/`(프로필 사진 NSU-130이 배포에 있으면 `private/profile-images/`도)의 객체·버전 삭제(`s3:DeleteObject`·`s3:DeleteObjectVersion`) 권한을 준다. 서버 역할의 프로필 사진 권한([ADR profile_image/00](../adr/profile_image/00_profile_image_api.md) "배포 때 필요한 것")과는 따로다. 지우는 데 읽기는 필요 없으므로 `s3:GetObject`를 주지 않고 `s3:*`로 넓히지 않는다. 버전 관리를 켜지 않아도(D2) 버전 권한 두 개는 둔다. 한 번 켠 버킷은 끌 수 없고 일시 중지만 되어 이전 버전이 남을 수 있고, 초기화 3단계가 버전 목록으로 남은 것이 없음을 확인하기 때문이다. 서버 역할(D2)에는 버전 목록 조회·버전 삭제 권한을 더하지 않는다 | [초기화 runbook](./demo_reset.md) 3단계, NSU-89 ADR `music_upload/04` §12의 NSU-129 행(PR #323), NSU-89 계약 04 §3.2(서류 열람은 운영 담당 역할로 따로, NSU-104) | NSU-151 | 운영자 자격으로 삭제 권한을 준 접두어마다 객체 버전 목록이 조회되고, 그 권한 정책에 `s3:GetObject`가 없다 | |
| D5 | PostgreSQL 18과 pgvector 0.8.6. NSU-89의 업로드가 쓰는 `transaction_timeout`은 PostgreSQL 17부터 있다. DB·역할·연결에 이 값을 따로 두면 `0`이거나 2분(`music.transaction-timeout`) 이하여야 한다. 더 길면 곡 업로드와 등록 정보 제출이 `500`이고 곡 시드(A4)가 실패한다 | [backend README](../../backend/README.md), `music_upload/04` §5 | NSU-151 | `SHOW server_version`이 18로 시작한다. 앱의 DB 계정으로 본 `SHOW transaction_timeout`이 `0`이거나 2분 이하다 | |
| D6 | NSU-191(PR #386)의 마이그레이션 V26(장소 종류 CHECK)과 V28(행사 찾기 부분 인덱스)은 표를 읽는 동안 `events`의 쓰기(V26은 읽기도)를 막는다. 그 배포 직전에 대상 DB에서 먼저 `SELECT to_regclass('public.events');`와 `SELECT version FROM flyway_schema_history WHERE version = '5';`(표가 없으면 생략)를 본다. `events`가 없고 V5 기록도 없으면 새 DB다. "새 DB, 기존 행사 없음"을 기록하고 배포한다. V5 기록이 있는데 표가 없으면 배포하지 않는다. 표가 있으면 `SELECT count(*) FROM events;`, `SELECT pg_size_pretty(pg_table_size('events'));`, `SELECT indexname, indexdef FROM pg_indexes WHERE tablename = 'events';`를 돌린다. 행 수 10만 건 이하, 표 크기 256MB 이하, `idx_events_open_start_at` 없음이면 배포한다. 하나라도 어기면 배포하지 않고 NSU-191 설계 세션(없으면 지휘 세션)에 결과를 넘긴다. 마이그레이션을 다시 설계해야 한다 | [ADR event_management/07](../adr/event_management/07_event_search_and_update_revision.md) 결정 9 "배포 직전 확인", [ADR event_management/08](../adr/event_management/08_event_venue_type.md) 결정 8, [db_timeouts/00](../adr/db_timeouts/00_statement_and_socket_timeout.md) 결정 4 | NSU-151(배포 담당) | 쿼리 결과를 배포 기록에 남긴다 | |
| D7 | NSU-59(PR #419)의 마이그레이션 V33(게시판 분류마다 목록 부분 인덱스)은 인덱스를 만드는 동안 `board_posts`의 쓰기를 막고, 맨 끝의 옛 인덱스 삭제는 커밋까지 읽기도 막는다. 그 배포 직전에 대상 DB에서 ADR board_posts/01 "배포 직전 확인"을 그 절에 적힌 그대로 따른다(서버 버전, Flyway 기록, 표 크기·인덱스 조회와 0~5번 판정). 판정 번호마다 그 절이 정한 대로 배포하거나 멈춘다. 이 행에 절차를 옮겨 적지 않는다. 절이 바뀌면 그 절을 따른다 | [ADR board_posts/01](../adr/board_posts/01_board_post_list_and_detail.md) "배포 직전 확인"·"롤백", [db_timeouts/00](../adr/db_timeouts/00_statement_and_socket_timeout.md) 결정 4 | NSU-151(배포 담당) | 조회 결과와 판정 번호를 배포 기록에 남긴다 | |
| D8 | 게시판 목록·상세(NSU-59, PR #419)가 든 버전을 허용 목록 밖 계정이 접속할 수 있는 시연 서버에 배포하기 직전, 그 서버의 팀 전용 접속 제한(N5)을 걷기 직전, 그리고 목록·상세가 열린 그 서버의 화면 번들을 바꾸거나 되돌리기 직전([demo_aws_setup](demo_aws_setup.md) 9-6)에 [계약 14](../api/14_board_posts.md) §9 "배포 전 확인"을 따른다(지우지 않은 게시글이 0건인지, 1건 이상이면 배포된 `/privacy`, 번들 교체면 올릴 번들의 `/privacy`에 작성자 표시 이름 문장이 있는지). 둘 다 아니면 그 배포·접속 제한 걷기·번들 교체를 멈춘다. 이 행에 절차를 옮겨 적지 않는다 | [계약 14](../api/14_board_posts.md) §9 "배포 전 확인" | NSU-151(배포 담당) | 게시글 수 또는 `/privacy` 확인 결과를 배포 기록에 남긴다 | |
| D9 | NSU-255(PR #440)의 마이그레이션 V35(`pg_trgm`과 게시글 제목·본문 trigram 인덱스)는 인덱스를 만드는 동안 `board_posts`의 쓰기를 막는다. 그 배포 직전에 대상 DB에서 ADR board_posts/03 "배포 직전 확인"을 그 절에 적힌 그대로 따르고, 판정 번호마다 그 절이 정한 대로 배포하거나 멈춘다. 배포 뒤에는 같은 ADR "배포 뒤 확인"(한글 trigram)을 본다. 화면이 검색어를 보내기 시작한 뒤 이 버전보다 앞으로 앱을 되돌릴 때는 같은 ADR "롤백"대로 화면 번들을 먼저 되돌린다. 이 행에 절차를 옮겨 적지 않는다 | [ADR board_posts/03](../adr/board_posts/03_board_post_search.md) "배포 직전 확인"·"롤백" | NSU-151(배포 담당) | 조회 결과와 판정 번호, 배포 뒤 확인 결과를 배포 기록에 남긴다 | |

시연 서버의 Redis는 ElastiCache라 D1의 `CONFIG GET`·데이터 폴더 확인과 D3의 "저절로 다시 뜨지 않는다"를 [ADR demo_environment/02](../adr/demo_environment/02_aws_demo_infrastructure.md) "Redis" 절의 대체 확인과 재가동 표지 키 감시로 바꾼다. D1·D3의 확인은 Redis를 다시 시작하거나 멈춘다. 인증 코드를 한 통도 보내기 전에 끝내고, 끝난 뒤 §3.4 "Redis 재가동 절차"를 1번부터 해 재가동 표지 키를 넣는다(첫 배포면 그 절차의 예외다).

### 2.4 설정과 비밀 값

| # | 요구 | 근거 | 설정 | 확인 | 결과 |
|---|---|---|---|---|---|
| S1 | `APP_ENVIRONMENT=DEMO`, `SPRING_PROFILES_ACTIVE=demo`(이전 버전 롤백용) | [backend README "실명 본인확인 설정"](../../backend/README.md#실명-본인확인-설정-nsu-105), NSU-129 본문 | NSU-151 | 서버가 뜬다 | |
| S2 | `IDENTITY_VERIFICATION_PROVIDER=PORTONE_TEST`, `PORTONE_*` 다섯 값, `IDENTITY_NAME_ENCRYPTION_KEY`. 채널 검사에 쓰는 값(`pgProvider`·`pgMerchantId`)은 [ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "출처 결정" | 같은 README 절 | NSU-151 | 아래 PortOne 조회가 `404`. 리허설: KCP 테스트 본인확인 한 건 | |
| S3 | 비밀 값은 AWS Systems Manager Parameter Store 표준 SecureString에 둔다. 저장소·문서·Slack·로그·이미지에 남기지 않는다 | [ADR 01](../adr/identity_verification/01_identity_verification_attempt_and_record.md) "이름 암호화 키" | NSU-151 | NSU-151 AC | |
| S4 | `SIGNUP_REQUIRED_TERMS`는 `service`·`privacy`·`demo-notice`·`overseas-transfer`. 값은 배포 커밋의 `frontend/src/features/auth/signup-terms.js`에 있는 `id:버전` 네 쌍이다(처음 값 `service:v1,privacy:v1,demo-notice:v1,overseas-transfer:v1`). 약관 글자가 바뀐 커밋은 버전이 올라가므로 화면과 이 값을 **같은 배포**로 낸다 | [가입 계약 §1.1·§2](../api/signup-terms-and-send-limits.md), [ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 3번 | NSU-152(화면 상수는 이성범 님, NSU-129 요청) | 화면에서 가입 한 번 | |
| S5 | `music.registry.provider=DEMO`와 가상 값 속성 4개(`music.registry.demo.registration-number`·`.classification`·`.title`·`.holder-name`). 환경 변수는 `MUSIC_REGISTRY_PROVIDER`와 `MUSIC_REGISTRY_DEMO_REGISTRATION_NUMBER`·`_CLASSIFICATION`·`_TITLE`·`_HOLDER_NAME`이다([music.properties](../../backend/src/main/resources/config/music.properties)). 네 값은 비울 수 없다. 번호는 `DEMO-`로 시작하고 30자 이내이며 앞뒤에 공백이나 보이지 않는 글자가 없어야 한다. `.classification`은 문자열 `음악` 하나(앞뒤 공백을 지우고 NFC로 맞춰 비교한다. 다른 값이면 서버가 시작하지 않는다), 이름은 B의 Mock 시드 이름과 같은 글자. 값은 NSU-129 본문. `music.registry.provider`가 `NONE`이 아닌데 저장소가 꺼져 있으면(D2) 서버가 시작하지 않는다. 화면의 `verification-badge.js`가 등록부 출처를 가르는 수정(NSU-89 설계가 이성범 님에게 요청)이 없으면 가상 일치가 실명 일치처럼 보인다. 수정이 배포에 없으면 팀만 접속하는 동안에는 배지가 나오는 화면(Trust Profile, 내 정보)을 열지 않고 API 응답으로 보인다. 서버를 외부에 열 때는 수정이 배포에 있어야 한다(2026-12-03 사용자 결정, 지휘 세션 전달). 방문자가 그 화면을 열 수 있기 때문이다. 가상 값에 한글이 있으므로 backend 컨테이너의 문자 로캘은 UTF-8이어야 한다. 문자 로캘은 `LC_ALL`이 정하고, 비었으면 `LC_CTYPE`, 그것도 비었으면 `LANG`이 정한다. 그 값이 `C`·`POSIX`이거나 셋 다 비었으면 값이 깨져 서버가 시작하지 않는다(2026-12-07 로컬 `eclipse-temurin:25-jre`에서 확인) | NSU-89 ADR `music_upload/04` §9(PR #323) | NSU-151 | 서버가 뜬다. 안 뜨면 시연 서버의 compose 구성(NSU-150, PR #342, 머지 전)에서 `docker compose run --rm --no-deps --entrypoint java backend -XshowSettings:properties -version`의 `sun.jnu.encoding`이 `UTF-8`인지 본다. 리허설: 대본 4단계가 통과한다. 공개 전: 배지 수정이 배포 커밋에 있다 | |
| S6 | `VERIFICATION_SLACK_WEBHOOK_URL`. YouTube ID 확인 작업의 경고도 같은 webhook으로 온다 | [backend README "가입 인증 알림과 시간 설정"](../../backend/README.md#가입-인증-알림과-시간-설정) | NSU-151 | 설정 값이 들어 있다. 리허설: 80% 알림이 `#dev`에 한 번 온다(§3.2) | |
| S7 | 외부 계정 플랫폼은 NSU-158 필터가 배포에 들어가기 전까지 끈다: `EXTERNAL_ACCOUNT_YOUTUBE_ENABLED=false`, `EXTERNAL_ACCOUNT_SPOTIFY_ENABLED=false` | [external_links/00](../adr/external_links/00_external_account_links.md) 9번 | NSU-151 | 설정 확인 | |
| S8 | 서버에는 `app.scheduling.enabled`를 두지 않는다 | [backend README "Mock 본인확인 시드 jar"](../../backend/README.md#mock-본인확인-시드-jar) | NSU-152 | 설정 확인 | |
| S9 | 문자·메일 발송 설정(`SOLAPI_*`, `RESEND_*`). Resend는 시연 전용 계정을 쓰고 받는 메일(inbound)을 설정하지 않는다. 하루 할당량이 계정 단위이고 받은 메일도 세기 때문이다. **유료 충전·요금제 변경은 사람 승인** | ADR 00 "인증 메시지 발송 한도", [가입 계약 §1.2](../api/signup-terms-and-send-limits.md) | NSU-151 | Resend 계정에 다른 서비스의 발송과 받는 메일 설정이 없다. 팀 번호·팀 메일로 한 번씩 보낸다 | |
| S10 | NSU-63(AI 추천 연동, PR #321)이 `main`에 있어 모든 배포와 시드 jar 실행에 `RECOMMENDATION_AI_BASE_URL`이 필요하다. `http`·`https` 주소이고 호스트와 포트까지만 적는다(끝의 `/`, 경로, 쿼리, `#` 뒤의 값, `사용자@`는 안 된다). 기본값이 없어, 비었거나 형식이 틀리면 서버와 시드가 시작하지 않는다. AI 추천을 켠 아티스트(NSU-201, PR #330)의 `ACTIVE` 곡이 없으면 후보가 없어 행사 추천은 `201`과 빈 목록이다. 추천 생성을 시연 서버에 공개하는 배포는 NSU-88 머지(PR #329, 2026-12-05) 뒤다. 즉시 추천(NSU-122)을 담은 배포도 같다(§4 "즉시 추천 배포 기준"). Backend는 1대로 띄운다(NSU-122의 동시 호출 상한이 프로세스 안 장치, `recommendation_generation/01`, PR #332). 시연 AI 서버를 만들고 이 주소를 넣는 순서는 [AI 서버 절차](./demo_ai_server.md) | NSU-63 ADR `recommendation_generation/00`(PR #321) | NSU-151 | 서버가 뜬다. 공개 전: NSU-88이 배포 커밋에 있다 | |
| S16 | AI 서버 서비스 토큰(NSU-221)은 환경 변수 `RECOMMENDATION_AI_SERVICE_TOKEN` 하나다. 비우면 Spring은 `Authorization` 머리글 없이 보낸다. 값은 b64token 문자(영문, 숫자, `-._~+/`, 끝의 `=`)로 끝의 `=`를 뺀 96자 이상, 전체 512자 이하이고 `openssl rand -hex 48`로 만든다(`openssl rand -base64`는 줄이 바뀌어 거절된다). 값이 있으면 AI 주소(S10, 음원 등록을 켰으면 S14도)가 `https`이거나 이 컴퓨터의 `http`(`127.0.0.1`, `localhost`)여야 서버가 시작하고, `LOG_LOCAL_MODE=true`와는 함께 쓸 수 없다. AI 호출은 JVM 프록시 설정(`-Dhttp.proxyHost` 등)을 따르지 않고 AI 주소로 직접 연결한다. 값은 환경 변수로만 넣고(명령행 인수로 넘기지 않는다) 저장소·문서·Slack·이슈·PR·로그에 남기지 않는다. **선후는 정해졌다: Spring이 토큰을 보내도록 배포하고 확인한 뒤 서버 협의 스레드에 알리고, 그다음 AI가 `401` 확인을 켠다**(12-07 사용자 결정, GitHub #361. 023 Decision 8은 AI 담당 확인 대기). **2026-12-11 결정(NSU-230): 공개는 토큰 없이 VPC 피어링 안의 `http`로 한다([AI 서버 절차](./demo_ai_server.md) 0절). 토큰은 AI 주소를 `https`로 바꾼 뒤에 켜며 날짜는 미정이다**(같은 ADR §6.1·§9). AI의 `401` 확인을 켠 뒤의 확인 (가)(나)(다)와 유출이 의심될 때의 교체는 같은 ADR §9를 따른다. (가)에 보내는 고정 본문은 `{"canonicalText":"pop music","candidates":[{"musicId":"<시험 곡 musicId>","audioRevision":<시험 곡 audioRevision>}]}`다 | [ADR ai_server_auth/00](../adr/ai_server_auth/00_spring_ai_service_token.md), 서버 협의 023(머리글, `401` 확인 규칙과 검사 순서, 길이 96~512자는 Accepted. b64token 문자 집합·https·켜는 순서(Decision 8)·교체는 Proposed) | NSU-151 | 토큰 없는 배포(2026-12-11 결정): 기동 로그에 `WARN` "AI 서버 서비스 토큰이 없다"가 있고, [AI 서버 절차](./demo_ai_server.md) ④ "확인"에서 Spring 서버의 요청은 `200`, 밖의 요청은 시간 초과다. 토큰을 켠 배포: 기동 로그에 `INFO` "AI 서버 서비스 토큰을 설정했다"가 있다(`WARN`이면 값이 빠진 것이다). 토큰을 켠 뒤: ADR §9의 (가)(나)(다) | |
| S11 | `SPRING_FLYWAY_URL`·`SPRING_FLYWAY_USER`를 두지 않는다. 마이그레이션 전용 연결을 쓰려면 `SPRING_FLYWAY_URL`에 `options=-c%20statement_timeout%3D10s&socketTimeout=30`을 붙인다. 붙이지 않으면 앱이 마이그레이션 전에 시작하지 않는다(NSU-155, PR #316) | [ADR db_timeouts/00](../adr/db_timeouts/00_statement_and_socket_timeout.md) | NSU-151·152 | 설정 확인 | |
| S12 | Access Token 서명 키 하나에는 수명 하나만 쓴다. `JWT_ACCESS_TOKEN_TTL`을 바꾸는 배포(되돌리는 배포 포함)는 같은 배포에서 `JWT_ACCESS_TOKEN_SECRET`도 새 값으로 바꾼다. 서버는 발급 때의 수명으로 만료 시각을 서명하고 뒤의 설정 변경을 따르지 않기 때문이다. 키를 바꾸면 이전 Access Token은 바로 `401`이다. Refresh Token은 Redis에 있어 재발급은 계속 된다 | `JwtAccessTokenService`, `JwtConfig`(HS256 키 하나). [초기화 runbook의 창구 탈퇴 순서](./demo_reset.md#창구로-받은-탈퇴-요청)가 이 요구에 기댄다 | NSU-151·152 | 수명을 바꾼 배포: 바꾸기 전에 받은 시험 Access Token이 배포 직후 `401`. 바꾸지 않은 배포는 앞 배포와 같은 값인지 본다 | |
| S13 | 곡 업로드와 등록 정보 제출은 받은 파일을 backend의 임시 디렉터리에 쓴다. 동시에 최대 288MiB(파싱 자리 8 × 요청 상한 36MiB)다 | NSU-89 ADR `music_upload/04` §5 | NSU-151·152 | 앱 계정이 임시 디렉터리에 파일을 만들 수 있고 여유 공간이 288MiB 이상이다. 리허설: 대본 3단계 업로드가 `201`이다 | |
| S14 | 음원 등록(NSU-63 PR-B, PR #335)이 든 배포에서는 `music.ai-registration.enabled=true`로 켠다. 기본값이 `false`라 켜지 않으면 올린 곡이 `PROCESSING`에 머물고 추천에 나오지 않는다. 켜려면 `MUSIC_STORAGE_ENABLED=true`(D2)와 `music.ai-registration.base-url`(그 설계의 기본값은 S10의 `RECOMMENDATION_AI_BASE_URL`)이 있어야 서버가 시작한다. **켜는 것은 사람 승인**이고, 승인 전에 그 설계의 "켜기 전에 확인하는 것"(서버 협의 019 Accepted와 AI 구현, D2의 `s3:GetObject`, NSU-201 머지, AI 담당에게 확인할 항목)을 모두 본다. ACTIVE 통지(`music.ai-registration.notify-active.enabled`, 기본 `false`)는 서버 협의 020이 Accepted이고 AI가 구현한 뒤 따로 켠다. AI가 거절한 곡의 자동 삭제(`music.ai-rejection.delete-enabled`, 기본 `false`)는 [ADR music_upload/05](../adr/music_upload/05_audio_validation_split_and_ai_rejection.md) §12의 켜는 조건을 확인하기 전까지 켜지 않는다(같은 ADR §11의 NSU-129 규칙). 시연 서버에서 켜는 방법은 [AI 서버 절차](./demo_ai_server.md) ⑤ | [ADR music_upload/06](../adr/music_upload/06_ai_audio_registration.md) §15(PR #335, `main`에 있다) | NSU-151 | 서버가 뜬다. 공개 전: 켠 뒤 올린 추천 곡(A5)이 `ACTIVE`가 된다(리허설 전에 켰으면 리허설에서 본다) | |
| S15 | 재생 스위치 `MUSIC_PLAYBACK_ENABLED`(기본 `false`). 2026-12-12 공개 배포에서는 켜지 않는다(2026-12-07 사용자 결정). 꺼져 있으면 곡 재생 주소 API가 `503 PLAYBACK_UNAVAILABLE`이고 추천 응답의 `isPlaybackEnabled`가 `false`다. 켜려면 `MUSIC_STORAGE_ENABLED=true`(D2)여야 서버가 시작한다. 켜면 즉시 추천 재생 표의 서명 키 `MUSIC_PLAYBACK_TOKEN_SECRET`(Base64, 디코드해 32바이트 이상. `openssl rand -base64 32`로 만들어 `put-secret.sh MUSIC_PLAYBACK_TOKEN_SECRET`로 넣는다)도 있어야 서버가 시작한다. 키를 바꾸면 화면에 남은 즉시 추천 결과의 재생이 `409`가 되어 다시 검색해야 한다. 주소의 서명 기간 `music.playback.url-ttl`은 기본 10분이고, 1분~10분 밖이면 서버가 시작하지 않는다. 한 번 켠 뒤 다시 꺼도 처리방침의 재생 문장은 빼지 않는다(재생 기록이 초기화 때까지 남는다, demo_environment/00 부록 B). 켜기 전에 이미 올린 원본(`private/ai-samples/`)에도 `Cache-Control: no-store` 메타데이터를 넣는다(이 배포부터 새로 올리는 원본은 서버가 넣는다). 끄거나 NSU-104가 없는 버전으로 되돌릴 때는 §4의 살아 있는 주소 조건을 따른다. 켜기 전에 AI 분석 동의 문구 v2를 화면(`ai-analysis-consent.js`)과 서버 설정(`ai-recommendation.consent-term=ai-analysis:v2`)에 같은 배포로 올린다(즉시 추천 재생이 문구 v1보다 듣는 사람을 넓힌다, [ADR recommendation_generation/04](../adr/recommendation_generation/04_instant_recommendation_playback.md) D12). 외부에 공개하기 전(허용 목록 밖 계정도 AI 추천을 켤 수 있는 서버를 열기 전)에 v1 동의 행이 남아 있으면 재동의를 받거나, 즉시 추천 재생을 v2 동의자의 곡으로 제한하는 버전 조건을 넣는다. **켜는 것은 사람 승인**이고, 승인 전에 §4의 재생 행 두 개(처리방침의 재생 문장, 중단한 곡의 발급된 주소 차단 NSU-104)와 D2의 `s3:GetObject`, 동의 문구 v2, 즉시 추천의 받는 사람 확대에 대한 팀 결정(SSOT `STORAGE-103`·`SEC-119` v1.38 초안의 Human Confirm 링크, [ADR recommendation_generation/04](../adr/recommendation_generation/04_instant_recommendation_playback.md) D12)을 모두 본다. 시연 서버에서 시연 기간에만 켜는 경우는 NSU-104 행을 보지 않는다(2026-12-13 사용자 결정, §3.6). 시연 기간은 2026-12-14 결정 뒤 시연 서버의 첫 배포부터 스위치를 끄는 날까지다(2026-12-14 오후 사용자 결정 "이 스위치를 지금부터 켜"). 12-16 배포를 기다리지 않는다. 켜는 순서는 다음과 같다. ① Parameter Store `/nsu-demo/MUSIC_PLAYBACK_ENABLED`가 `true`여야 한다(없으면 `backend/deploy/aws/put-secret.sh MUSIC_PLAYBACK_ENABLED`, 있고 `false`면 `--overwrite`를 붙인다). ② Spring 서버에서 `sudo /opt/nsu-demo/bin/write-env.sh && sudo /opt/nsu-demo/bin/deploy-backend.sh`로 환경 파일을 다시 만들고 backend 컨테이너를 다시 만든다(`deploy-backend.sh`가 `--force-recreate`로 컨테이너를 만들 때 환경 파일을 읽으므로, 재시작만으로는 새 값이 적용되지 않을 수 있다). 사람 승인과 아래의 켜기 전 확인은 이 순서 앞에서 끝나 있어야 한다. 시연(12-18)이 끝난 뒤에도 끄는 날까지 켜 두고, 끄는 날은 12-19 이후다(켜는 때를 뺀 기간은 2026-12-13 밤 사용자 결정 "재생함, 16일에 켜서 계속 켜 둠"대로다). 이 결정이 앞의 "켜기를 승인할 때 사람이 정한 시작·종료 시각"을 대체하므로 시작·종료 시각을 따로 승인받지 않는다. 서버는 주소를 발급할 때 스위치 값만 보고 시연 종료 시각은 보지 않는다. 그래서 새 발급이 멈추는 때는 끄는 설정이 모든 인스턴스에 반영된 때이고, 12-18 시연이 끝난 뒤 끄는 날까지도 자격을 갖춘 행사 관계자가 주소를 받는다. 이 구간도 같은 예외에 넣는다(2026-12-14 사용자 결정). 서버 동작과 문서의 범위가 같다. 켜는 것이 사람 승인이라는 점과 켜기 전 확인은 그대로다. 시연 예외도 처리방침 행은 건너뛰지 않는다. 그 행은 재생 문장이 있는지만 보지 않고, 원본 재생 주소를 받는 사람에 즉시 추천으로 그 곡을 받은 행사 관계자(받은 뒤 24시간 안)가 들어 있는지도 본다([ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 부록 B 4번). 다르면 스위치를 켜지 않는다. 시연이 끝나면(12-19 이후) 끈다. 시연 기간 사이의 리허설도 같은 기간에 든다(2026-12-13 사용자 결정 `nsu-219-rehearsal-in-demo-window`). 처리방침 확인은 리허설에도 그대로 한다. 받는 사람 확대의 팀 결정이 없으면 이 스위치를 켜지 않는다. 스위치 하나가 행사 추천과 즉시 추천의 재생을 함께 켜기 때문이다. 다만 시연 서버에서 시연 기간 동안 켜는 것은 2026-12-13 사용자 결정(`nsu-219-demo-listener-scope`)으로 받는 사람 확대를 시연 한정으로 확정한 범위다. 시연 서버 밖이나 시연 기간 밖에서 켜려면 SSOT v1.38의 팀 Human Confirm이 있어야 한다 | [ADR recommendation_generation/03](../adr/recommendation_generation/03_event_recommendation_playback.md) D2·D4, [04](../adr/recommendation_generation/04_instant_recommendation_playback.md) D3 | NSU-151, NSU-219 | 꺼진 배포: 곡 재생 주소 요청이 `503 PLAYBACK_UNAVAILABLE`이고 추천 생성 응답의 `isPlaybackEnabled`가 `false`다. 즉시 추천 응답도 `isPlaybackEnabled`가 `false`이고 `playbackToken`이 모두 `null`이다. 켰다가 끈 배포: `SELECT EXISTS (SELECT 1 FROM audio_url_issuances)`가 참이면 `/privacy`에 재생 문장이 있다. 켜기 전: 발급한 재생 주소가 `https://`로 시작한다(서명과 세션 토큰이 평문으로 오가지 않게 하고, HTTPS 화면에서 `http://` 원본은 브라우저가 막는다). 배포의 실제 S3에서 시험 원본의 재생 주소로 `GET`(`200`)과 `Range: bytes=0-99` `GET`(`206`)을 보내 둘 다 `Cache-Control: no-store`인지 본다 | |
| S17 | 행사 찾기 공개 스위치 `EVENT_SEARCH_ENABLED`(`event.search.enabled`, 기본 `false`). 꺼져 있으면 행사 찾기 두 API가 `503 EVENT_SEARCH_UNAVAILABLE`이고 행사 수정의 `revision`은 선택이다. 켜면 찾기가 열리고 `revision` 없는 수정은 `400 VALIDATION_ERROR`다. 켜기 전에 연 옛 탭의 저장은 `400`이 되고 새로고침하면 된다. 꺼진 동안에도 `revision` 없이 PRIVATE 행사를 PUBLIC으로 바꾸는 수정은 `400`이다(켠 뒤 첫 목록에 되돌아간 행사가 나오지 않게). NSU-191이 든 첫 배포는 끈 채로 낸다. **켜는 것은 사람 승인**이고, 승인 전에 둘을 본다: (1) 수정 화면이 `revision`을 보내고 `409 EVENT_CHANGED`를 안내하는 화면(NSU-229)이 배포에 있다. (2) 배포된 서버에서 수정 화면의 저장이 `200`이고 응답의 `revision`이 커진다. 같은 행사를 두 탭에서 열어 한 탭에서 저장한 뒤 다른 탭에서 저장하면 `409` 안내가 나오고 행사가 바뀌지 않는다. 설정은 시작할 때 읽어 바꾸면 다시 시작한다 | [ADR event_management/07](../adr/event_management/07_event_search_and_update_revision.md) 결정 13, [15 §1](../api/15_event_search.md) | NSU-151 | 꺼진 배포: `GET /api/v1/events`가 `503 EVENT_SEARCH_UNAVAILABLE`이다. 켠 배포: 같은 요청이 `200`이고, `revision`을 뺀 행사 수정이 `400 VALIDATION_ERROR`다 | |

S2의 PortOne 조회는 시연 서버 안에서, 서버와 같은 환경 변수를 가진 `bash`로 한다. 아직 실행해 보지 않았다. 비밀 값을 명령 인수에 남기지 않는다.

```bash
curl -sS -o /dev/null -w '%{http_code}\n' \
  -H @<(printf 'Authorization: PortOne %s\n' "$PORTONE_API_SECRET") \
  "https://api.portone.io/identity-verifications/$(openssl rand -hex 16)?storeId=$PORTONE_STORE_ID"
# 404: 비밀 값이 맞다. 401·403: 틀렸다.
```

### 2.5 시드 계정

| # | 요구 | 근거 | 담당 | 결과 |
|---|---|---|---|---|
| A1 | 허용 목록에 넣을 주소: `<팀 메일>+demo-artist-01`~`10`(A와 예비 A'), `<팀 메일>+demo-artist-b-01`~`10`(B), `<팀 메일>+demo-artist-rec-01`~`03`(추천 곡 아티스트, A5), EVENT_PARTNER 시드 계정. 설정 이름은 `DEMO_WRITE_ALLOWED_EMAILS`(쉼표 구분)다. 비거나 빠뜨리면 팀 계정의 쓰기도 막힌다. 비밀번호가 있는(이메일 가입 형태) 계정만 허용 목록으로 판정된다 | [ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "공개 쓰기"·"리허설", NSU-129 | NSU-158(필터), NSU-129(주소·시드) | |
| A2 | 허용 목록의 모든 계정(A1) 비밀번호는 저장소 밖의 무작위 시크릿으로 둔다. 시드가 만들지 않는 계정도 같다. 스크립트·문서·로그에 적지 않는다 | ADR 00 "리허설" | NSU-129 | |
| A3 | 시드는 시연 서버 안에서, 서버와 같은 빌드의 시드 jar로 돌린다(실행자 NSU-129 담당). 같은 버전의 서버를 먼저 배포한다. 이메일·이름·비밀번호는 표준입력으로만 넣는다. 회차 시드(`DemoRoundSeed`)의 입력, 실행 순서, 약관 동의는 [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) §3·§8·§9를 따른다 | [backend README "Mock 본인확인 시드 jar"](../../backend/README.md#mock-본인확인-시드-jar) | NSU-129 | |
| A4 | B의 곡은 일반 업로드가 아니라 곡 시드(`DemoMusicSeed`, A3의 시드 jar)가 넣는다. B 계정에 `IdentitySeed`로 Mock 본인확인을 만든 뒤 곡마다 한 번 실행하고, 이메일·곡 제목·MP3 경로 세 줄을 표준입력으로 넣는다. 실행은 `java -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Dloader.main=com.nsu.capstone.music.DemoMusicSeed -cp <시드 jar> org.springframework.boot.loader.launch.PropertiesLauncher`다(`java -jar`로 돌리면 본인확인 시드가 실행된다. 인코딩 옵션 세 개의 이유는 [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) §1). 서버와 같은 설정(S10의 `RECOMMENDATION_AI_BASE_URL` 포함)과 저장소 설정(D2의 `MUSIC_STORAGE_*`, `private/ai-samples/`의 `PutObject`)이 필요하고, MP3 경로는 시드 프로세스(컨테이너)가 읽을 수 있어야 한다. 넣은 곡의 음원 상태는 `PROCESSING`이다. 성공하면 표준출력에 `musicId=<UUID>` 한 줄이 찍히고, [시연 대본](./demo_script.md) 4단계가 그 값을 쓴다. MP3 56~60초(CBR이거나 Xing 머리말이 있는 파일, §3.1), `rights_basis = DEMO_SEED`(신고·동의 칸 비움), 저작권 등록 칸 5개는 모두 비움. 가상 등록번호가 하나라 **리허설마다 새 B**를 만든다 | NSU-89 ADR `music_upload/04` §9(2026-12-03 결정, PR #323) | NSU-89(곡 시드 코드·진입점, 머지), NSU-129(입력 준비·실행) | |
| A5 | 추천에 나올 곡은 추천 곡 아티스트 계정(A1)이 AI로 만든 시연 음원을 일반 업로드해 채운다. 계정은 시드하지 않고 팀원이 가입 화면이나 API로 만든다([ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) §10). 비밀번호가 있는 이메일 가입 형태이고 비밀번호는 A2를 따른다. 추천 장면에서 시드 행사를 쓰려면 프로필과 일정을 같은 ADR §10의 값에 맞춘다. 팀원이 KCP 테스트 본인확인(S2)을 하고, 아티스트 프로필(활동명 포함)을 저장하고, AI 추천을 켠 뒤 올린다. 프로필이 없는 계정의 곡은 추천에 나오지 않는다(행사 추천은 PR #321, 즉시 추천(NSU-122)은 PR #332가 그렇게 한다. 둘 다 `main`에 있다). 곡 제목은 "AI 생성 시연 음원"으로 시작한다. 팀은 권리 신고로 중단한 파일(§3.6)을 다른 시연 계정에도 다시 올리지 않는다. 계정 하나에 3곡까지다. AI가 거절한 곡은 자동 삭제를 켜기 전까지 `FAILED`로 남아 그 자리를 차지한다(NSU-205 PR #327, ADR `music_upload/05` §12). 계정이 세 개라 자리는 아홉 개다. MP3는 §3.1의 조건을 따른다. 음원 등록(PR #335)이 12-11 리허설 전에 배포돼 켜져 있으면(S14) 리허설 전에, 아니면 배포해 켠 뒤 외부에 열기 전에 `ACTIVE`를 확인한다(§3.1). 최소 1곡, 목표 3곡 | [ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md#추천에-나올-곡도-ai-생성-시연-음원으로-채운다) | NSU-129(NSU-89·201과 PR #335가 배포된 뒤) | |

시연 서버에 올리는 곡(A의 곡, B의 시드 곡, 추천 곡)은 모두 AI로 만든 음원을 쓴다. 배너와 가입 약관이 그렇게 알리기 때문이다. B의 곡 두 개는 AI로 만든 테스트 음원이다(NSU-129 본문).

A와 A'는 같은 목록을 쓰므로 한 회차에 두 개를 쓰고, 회차는 최대 5번이다. B의 곡(A4) 말고 계정·프로필·일정·행사는 회차 시드(`DemoRoundSeed`)가 만든다. 범위·값·회차 계획은 [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md)에 있다.

#### 시연 서버에서 시드 jar 실행

A3·A4의 시드를 시연 서버([ADR demo_environment/02](../adr/demo_environment/02_aws_demo_infrastructure.md#시드-실행))에서 돌리는 방법이다. backend와 같은 이미지·환경 파일·인스턴스 역할을 쓰는 일회성 컨테이너로 돌린다. NSU-151이 서버를 만든 뒤 12-11 리허설 전에 한 번 해 본다. 아직 실행해 보지 않았다.

운영자 컴퓨터에서:

1. 시연 서버에 배포한 이미지의 커밋을 확인한다(GHCR 태그 `sha-<커밋>`). 시드 jar는 이 커밋에서만 만든다(A3).
2. 그 커밋을 따로 꺼내 시드 jar를 만든다. 작업 중인 폴더에서 만들면 다른 커밋의 코드가 섞일 수 있다.

   ```bash
   git fetch origin
   git worktree add ../nsu-seed <커밋>
   cd ../nsu-seed/backend && ./gradlew seedJar
   # build/libs/nsu-capstone-0.0.1-SNAPSHOT-seed.jar
   ```

3. jar를 서버의 시드 폴더(예: `/opt/nsu-demo/seed`, 위치는 NSU-151이 정한다)에 SSH로 올린다(N7). 곡 시드(A4)면 MP3도 같은 폴더에 올린다.

   ```bash
   scp build/libs/nsu-capstone-0.0.1-SNAPSHOT-seed.jar <운영자>@<서버>:/opt/nsu-demo/seed/
   ```

4. RDS 수동 스냅샷을 만든다(ADR 02 "백업과 복구"). 서버의 인스턴스 역할에는 RDS 권한이 없으므로 운영자 컴퓨터에서 `aws sso login` 뒤에 한다.

   ```bash
   aws rds create-db-snapshot --db-instance-identifier <인스턴스> --db-snapshot-identifier pre-seed-<날짜>-<회차>
   aws rds wait db-snapshot-available --db-snapshot-identifier pre-seed-<날짜>-<회차>
   ```

서버에서:

5. 재가동 표지 키가 있는지 본다(§3.4 "Redis 재가동 절차").
6. backend 서비스 설정으로 일회성 컨테이너를 띄운다. `docker compose run`은 `-T`를 쓰지 않으면 호스트 쪽 표준출력이 터미널일 때만 컨테이너에 터미널을 붙인다(그래서 아래 명령 바깥에 `| cat`이나 `> 파일`을 붙이지 않는다. 아래 "12-10 점검"). `--service-ports` 없이는 포트를 열지 않는다. 시드가 스스로 HTTP 포트·Flyway·예약 작업을 끈다([backend README](../../backend/README.md#mock-본인확인-시드-jar)).

   ```bash
   # 회차 시드(DemoRoundSeed, A3): A, A', B, EVENT_PARTNER의 이메일과 비밀번호 8줄, 이어서 필수 약관 동의 4줄
   docker compose run --rm --no-deps \
     -v /opt/nsu-demo/seed:/seed:ro --entrypoint java \
     backend -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
     -Dloader.main=com.nsu.capstone.demo.DemoRoundSeed \
     -cp /seed/nsu-capstone-0.0.1-SNAPSHOT-seed.jar \
     org.springframework.boot.loader.launch.PropertiesLauncher

   # 본인확인 시드(IdentitySeed): 이메일, 이름
   docker compose run --rm --no-deps \
     -v /opt/nsu-demo/seed:/seed:ro --entrypoint java \
     backend -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
     -jar /seed/nsu-capstone-0.0.1-SNAPSHOT-seed.jar

   # 곡 시드(DemoMusicSeed, A4): 이메일, 곡 제목, MP3 경로(/seed/<파일>.mp3)
   docker compose run --rm --no-deps \
     -v /opt/nsu-demo/seed:/seed:ro --entrypoint java \
     backend -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
     -Dloader.main=com.nsu.capstone.music.DemoMusicSeed \
     -cp /seed/nsu-capstone-0.0.1-SNAPSHOT-seed.jar \
     org.springframework.boot.loader.launch.PropertiesLauncher
   ```

   입력값은 터미널에 직접 넣는다. 인코딩 옵션 세 개는 빼지 않는다(이유와 종료 코드는 [backend README "시연 회차 시드"](../../backend/README.md#시연-회차-시드)). 회차 시드와 본인확인 시드는 프롬프트를 띄우지만, 곡 시드는 프롬프트 없이 세 줄(이메일, 곡 제목, `/seed/<파일>.mp3`)을 차례로 읽는다. `-e`, `--env-file`, 명령 인수, 파일로 넘기지 않는다. 종료 코드는 backend README를 본다. 계정·행사 시드의 입력과 실행 순서는 [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) §8·§9를 따른다.
7. 끝나면 시드 폴더를 비우고(`rm -f /opt/nsu-demo/seed/*`), `docker ps -a`에 남은 일회성 컨테이너가 없는지 본다. 운영자 컴퓨터에서는 원래 저장소 폴더로 돌아가 `git worktree remove ../nsu-seed`로 꺼낸 폴더를 지운다.

조건: 런타임 이미지의 `PATH`에 `java`가 있어야 하고, 아래 "12-10 점검"을 하려면 `sh`도 있어야 한다(ADR 02 "시드 실행", NSU-152가 이미지를 정할 때의 조건). 시드 JVM이 backend와 함께 t3.small(2GiB)에서 돌므로, 리허설 전 시범 실행 때 메모리 사용량을 함께 본다. 시드 jar를 이미지에 넣거나 GHCR에 올리지 않는다.

### 2.6 화면 빌드·배포

| # | 요구 | 근거 | 설정 | 확인 | 결과 |
|---|---|---|---|---|---|
| F1 | 시연 서버 화면은 `VITE_AUTH_API=server`로 빌드한다. 설정이 없거나 `demo`면 화면이 API를 부르지 않는 체험 모드로 돈다 | [frontend/.env.example](../../frontend/.env.example), `auth-api.js`의 `AUTH_API_MODE` | NSU-152 | 가입 화면에 "체험 모드예요" 안내가 없고 가입 요청이 `/api`로 나간다 | |
| F2 | 빌드한 화면(`frontend/dist`)은 nginx가 `/api`와 같은 출처로 내보내고, 모든 화면 주소에 `index.html`을 돌려준다. 다른 출처에서 내보내지 않는다(`routes.js` 주석이 적은 `frontend/vercel.json`은 저장소에 없다) | [routes.js](../../frontend/src/routes.js) 주석, ADR 00 "공개 시작 조건" | NSU-152 | `/signup/artist`에서 새로고침해도 화면이 보인다 | |
| F3 | 서버를 외부에 열 때는 약관·처리방침의 자리표시자를 모두 채운 커밋이 배포돼 있어야 한다. 팀만 접속하는 동안에는 남아 있어도 된다. 자리표시자를 채우면 약관 버전이 오른다(S4). 그 커밋을 배포한 뒤 30분(가입 세션 TTL)이 지난 다음에 연다. 그 전에 만든 가입 세션은 옛 버전의 동의로 가입을 마칠 수 있다. AWS 리전이 국외면 `overseas-transfer` 약관과 처리방침에 더한다 | [ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 3번 | NSU-129(값 결정), 이성범 님(화면 반영), NSU-152(배포) | 아래 첫 명령이 성공한다. 공개 전: 둘째 명령의 결과가 0줄이다 | |
| F4 | 화면은 사용자가 아무것도 하기 전에 시연 서버 밖으로 요청하지 않는다(글꼴을 같은 출처에서 낸다) | [ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 7번 | 이성범 님(화면, NSU-129 요청), NSU-152(배포) | 새 브라우저에서 첫 화면, `/signup/artist`, `/privacy`를 열 때 개발자 도구 Network에 시연 서버가 아닌 주소가 없다 | |

F3 확인 명령. 첫 줄이 실패하면 가입 화면이 아직 계약을 따르지 않는 커밋이다. 둘째 줄은 서버를 외부에 열기 전에 결과가 0줄이어야 한다.

```bash
git cat-file -e <배포 커밋>:frontend/src/features/auth/signup-terms.js
git grep -nE '<(초기화 날짜|시행일|처리방침 창구 메일|개인정보 보호책임자|SMS 업체 법인명|AWS 리전|서버 호스팅 업체|외부 서비스 보존 기간)>' <배포 커밋> -- frontend/src/features/auth/signup-terms.js
```

## 3. 리허설 계획

| 날짜 | 필요한 것 |
|---|---|
| 12-09(수) | 화면 NSU-149(본인확인), NSU-198(Trust Profile), NSU-197(행사 상세) 요청 필요일 |
| 12-10(목) | 화면 NSU-199(등록 정보), NSU-192(댓글), NSU-126(검색창 즉시 추천, §4 공개 조건)과 NSU-129 화면 요청(아래 표) 필요일. 시연 서버(NSU-150~152)가 이날까지 떠 있어야 12-11 리허설을 할 수 있다. NSU-129 회차 시드를 점검 삼아 한 번 실행한다([ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) §8). 실행 전에 네 주소를 쓰기 허용 목록과 대조한다([README](../../backend/README.md#실행-전-허용-목록-대조)). 이때 컨테이너 터미널은 둔 채 JVM의 출력만 돌려 아무것도 묻지 않고 종료 코드 2로 끝나는지(같은 ADR 검증 9, 아래 §3.2 "12-10 점검: 출력을 돌린 실행의 거절"), README의 확인 SQL이 출력 6줄과 같은 값을 돌려주는지(검증 12)도 한 번 본다. |
| 12-11(금) | 리허설 |
| 12-12(토) | 시연. §4를 모두 채웠으면 09:00 뒤에 외부에 연다(§4 "여는 순서") |
| 12-25(금) | 공개 마지막 날. 밤에 접속을 다시 팀만으로 닫고 `/privacy`의 정적 안내만 남긴다(§3.5) |

이슈로 나눈 시연 화면(NSU-149·192·197~200)은 리허설 시작 조건이 아니다. 화면이 없는 단계는 [시연 대본](./demo_script.md)의 API 호출로 한다.

NSU-129 화면 요청(이성범 님, [#dev 글](https://nsu-capstone.slack.com/archives/C0BUSGZSA0P/p1796229090561429), 설계 기준은 [ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md))이 12-10까지 안 되면 다음과 같다.

| 요청 | 대신 하는 것 | 못 하는 것·남는 문제 |
|---|---|---|
| 가입 화면을 가입 계약에 맞추기 | 시연 계정은 시드가 만든다. 대본에 화면 가입 단계가 없다 | 화면 가입을 보여 줄 수 없다. §3.1의 가입 화면 조건이 채워지지 않아 리허설을 시작하지 않고, §4(외부 공개)도 채우지 못한다 |
| 시연 배너와 처리방침 화면 | 발표자가 말로 테스트 본인확인임을 알린다 | NSU-129 완료 기준 "모든 화면에 시연 환경 배너"와 §4(외부 공개)를 채우지 못한다 |
| 글꼴을 같은 출처에서 내기 | 화면 모양은 지금과 같다 | F4를 채우지 못해 리허설을 시작하지 않고(§3.1) 외부에 열지도 않는다. 화면을 열면 Google로 요청이 간다 |
| 저장 프로필을 계정에 묶기 | 팀만 접속하는 동안에는 발표자가 새 시크릿 창으로 시연한다 | 여럿이 쓰는 브라우저에서 앞 계정의 프로필이 보인다. §4(외부 공개)를 채우지 못한다 |
| 추천 결과 화면의 조건 이름과 체험판의 배지 문구 | 추천 장면은 시연 순서에 없다(12-05에 정한다). 저장 목록 화면은 열지 않는다 | 그 화면을 보이면 옛 이름과 문구가 보인다 |

NSU-201의 AI 추천 스위치 화면(마이페이지, NSU-201 계약 `docs/api/13_ai_recommendation_settings.md` §9. API는 PR #330으로 `main`에 있고 화면은 2026-12-05 `main`에 없다)이 없으면 추천 곡 계정의 AI 추천은 API 호출로 켠다. 이때 처리방침 7번의 "마이페이지의 AI 추천 스위치를 끄면" 문장은 화면과 맞지 않으므로, 창구 요청으로 철회한다고 바꾼 뒤 외부에 연다.

### 3.1 시작 조건

- [ ] NSU-127, NSU-89, NSU-128이 `main`에 머지됐다(셋 다 2026-12-03 머지).
- [ ] 그 `main`이 시연 서버에 배포됐고, §2의 "확인" 칸에서 "리허설:"과 "공개 전:" 뒤에 적은 것을 뺀 나머지를 마쳤다.
- [ ] 서버를 팀 밖에서 접속할 수 있게 열었다면 §4를 모두 채웠다(§1 관문 A).
- [ ] 배포하는 `main`의 가입 화면이 [가입 계약](../api/signup-terms-and-send-limits.md)을 따른다. 2026-12-02 `main`의 화면은 없어진 약관 `PUT`을 부르고 세션 생성에 `agreements`를 보내지 않아 화면 이메일 가입이 `400`이었다. PR #339(NSU-211, 2026-12-05 `main`)가 약관 동의를 세션 생성에 보내게 고쳤다(코드로 확인, 실행하지 않음). 배포한 커밋에서 화면 가입이 되는지 본다. 12-10까지 화면이 안 돼도 이 조건과 화면에 기대는 확인(S4의 화면 가입, F3의 첫 명령, F4)은 그대로 둔다. 화면 가입 없이 시드 계정과 API 호출만으로 리허설을 시작하지 않는다(2026-12-03 사용자 결정, 지휘 세션 전달). 배지 수정은 S5를 따른다.
- [ ] 시드가 있어 A, 예비 A', B(곡 두 개), EVENT_PARTNER, PRIVATE·PUBLIC 행사를 만들 수 있다. B의 곡 시드(`DemoMusicSeed`)와 본인확인 시드(`IdentitySeed`)와 계정·프로필·일정·행사를 만드는 회차 시드(`DemoRoundSeed`, [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md))는 `main`에 있다.
- [ ] 발표자 준비물이 있다([시연 대본](./demo_script.md) "준비물").
- [ ] 시연 음원 MP3(A가 3단계에서 올리는 파일, B의 곡 두 개, 추천 곡(A5))가 CBR이거나 Xing 머리말이 있고, AI 처리 코드로 읽히는 것을 확인했다. A의 파일과 B의 곡은 AI 담당에게 같은 처리 코드로 확인해 달라고 한다. 추천 곡은 음원 등록(NSU-63 PR-B, PR #335)이 배포돼 켜져 있으면(S14) 시연 서버에 올려 `ACTIVE`가 되는지 보고, 배포에 없거나 꺼져 있으면 같은 방법으로 AI 담당에게 확인한다. AI 담당의 파일 확인은 §4 "즉시 추천의 배포 기준"을 채우지 않는다. 곡이 추천에 나오려면 시연 서버에서 `ACTIVE`가 돼야 한다. 확인만을 위한 일반 업로드는 하지 않는다. 2026-12-03 AI 서버의 디코더는 Xing 머리말이 없는 VBR MP3를 58초 중 25.4초만 읽어 길이 검사에서 거절했다([NSU_CAPSTONE_AI#103](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE_AI/pull/103) 실험 README §6).

### 3.2 리허설 순서

1. Redis 재가동 표지 키가 있는지 본다(없으면 §3.4 "Redis 재가동 절차"부터). 회차 시드, A'·B 본인확인 시드, B 곡 시드 두 번을 [ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) §8의 순서로 실행해 새 A·A'·B와 행사를 만들고 출력한 ID를 적는다. 회차 시드는 실행 전에 네 주소가 쓰기 허용 목록에 있는지 대조하고 새 주소가 DB에 없는지 확인하고(§8), 실행하는 팀원이 필수 약관 동의를 입력한다(§9). 결과를 못 받았으면 §8 "결과를 받지 못했을 때"를 따른다.
2. [시연 대본](./demo_script.md) 1~5단계를 실행한다. 2단계의 KCP 테스트 본인확인(S2), 3단계 업로드 뒤 S3 객체(D2), 4단계(S5)가 배포 설정의 확인이다. 이어서 새 시드와 새 터미널로, 2단계를 할 수 없다고 보고 0 → 1 → "예비 계정 A'로 바꾸기" → 3 → 4 → 5를 한 번 해 본다.
3. 80% Slack 알림(S6)을 확인한다. `auth.signup-verification.email-daily-limit`을 잠시 낮추고 backend 컨테이너를 바꿔(인수 없는 `deploy-backend.sh`가 `--force-recreate`로 한다. `restart`는 바뀐 값을 읽지 않는다) 팀 메일로 코드를 보낸 뒤, 값을 되돌리고 같은 방식으로 다시 바꾼다. 알림을 한 번 보낸 이메일 창에서는 진짜 80% 알림이 다시 오지 않는다. 보냄 표지가 채널과 창으로만 남아(`VerificationAlertService`) 값을 되돌리거나 재시작해도 지워지지 않는다. 그래서 서버를 외부에 열거나 시연하는 때는 시험한 창이 끝난 뒤(다음 09:00 KST부터)로 둔다. 12-11 09:00 뒤에 시험하면 12-12 09:00부터 알림이 다시 온다.
4. 대본의 "리허설 완료 기준"을 확인하고, §2의 결과 칸을 채워 NSU-129에 남긴다.

#### 12-10 점검: 출력을 돌린 실행의 거절

[ADR demo_environment/03](../adr/demo_environment/03_demo_seed.md) 검증 9의 마지막 항목이다. 시연 서버의 컨테이너에서 출력을 돌린 회차 시드가 아무것도 묻지 않고 종료 코드 `2`로 끝나는지 한 번 본다. 입력을 읽기 전에 끝나므로 아무것도 만들지 않고 주소도 쓰지 않는다.

- 시연 서버에서 시드를 돌리는 `docker compose run` 명령(NSU-150, PR #342 "시연 서버에서 시드 jar 실행" 6번, 머지 전)에서 `--entrypoint`와 뒤의 명령만 아래처럼 바꾼다. 컨테이너 터미널은 그대로 두고, 컨테이너 안에서 JVM의 표준출력만 돌린다.
- 명령 바깥에 `| cat`이나 `> 파일`을 붙이지 않는다. `docker compose run`은 호스트 쪽 표준출력이 터미널이 아니면 컨테이너의 터미널을 끈다(`-T`의 기본값이 호스트의 표준출력으로 정해진다). 그러면 JVM은 터미널이 아닌 입력으로 읽어 거절하지 않고 입력을 기다리고, 파이프라인의 종료 코드는 `cat`의 것이라 JVM의 `2`가 보이지 않는다.
- 2026-12-06 로컬(Compose v5.6.1, 가짜 터미널)에서 확인했다. 바깥에 `| cat`을 붙이면 컨테이너의 표준입력·출력·오류가 모두 터미널이 아니었고, 컨테이너 안에서만 돌리면 표준출력만 터미널이 아니었으며 종료 코드 `2`가 그대로 나왔다. 배포 서버의 Compose 버전에서는 확인하지 않았다. 이 점검에서 본다.

```bash
docker compose version   # 점검 기록에 버전을 적는다
docker compose run --rm --no-deps \
  -v /opt/nsu-demo/seed:/seed:ro --entrypoint sh backend \
  -c 'exec java -Dstdin.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
    -Dloader.main=com.nsu.capstone.demo.DemoRoundSeed \
    -cp /seed/nsu-capstone-0.0.1-SNAPSHOT-seed.jar \
    org.springframework.boot.loader.launch.PropertiesLauncher > /dev/null'
echo "종료 코드: $?"
```

- 통과: 화면(표준오류)에 "출력을 돌리지 않고 다시 실행한다"로 끝나는 안내가 한 줄 나오고, 프롬프트나 입력 대기 없이 `종료 코드: 2`가 찍힌다.
- 실패: 입력을 기다리거나 다른 코드가 나온다. 아무것도 입력하지 않고 Ctrl-C로 끝내고, 원인을 찾기 전에는 회차 시드를 실행하지 않는다.
- 조건: 이미지에 `sh`가 있어야 한다. backend Dockerfile이 아직 없어(ADR 02 "시드 실행") NSU-151·152가 이미지를 정한다. `sh`가 없으면 이 점검을 할 수 없으므로 강석윤 님께 알린다.

### 3.3 시연 당일(12-12)

- §3.2 1번의 시드를 다시 실행해 A·A'·B와 행사를 새로 만든다. 리허설에서 본인확인한 A와 일치를 마친 B는 다시 쓰지 않는다.
- 새 터미널에서 시작한다.
- 서버가 팀만 접속하는 상태면 발표장 네트워크에서 N5의 (1)·(3)·(4)를 다시 본다. 어느 상태든 발표자 기기에서 본인확인 창이 열리는지 본다.
- Redis 재가동 표지 키가 있는지 본다(§3.4 "Redis 재가동 절차"). 없으면 그 절차부터 한다.
- 한 IP에서 여러 명이 가입하면(서버를 외부에 연 경우) 한도를 올리고 backend 컨테이너를 바꾼다(ADR 02 "비밀값", `restart`는 바뀐 값을 읽지 않는다). 괄호는 시간당 기본값이다: `SIGNUP_SESSION_HOURLY_LIMIT`(30), `auth.signup-verification.ip-hourly-limit`(20), `auth.signup-verification.ip-email-hourly-limit`(10), `LOGIN_HOURLY_LIMIT`(30), `OAUTH_HOURLY_LIMIT`(30).
- 서버 전체 이메일은 하루 80회다(Resend Free 하루 100통보다 작게 둔 값). 더 필요하면 요금제를 먼저 바꿔야 하고, 유료라 사람 승인이 필요하다.
- 12-12에 올린 한도는 그날 시연이 끝나면 기본값으로 되돌리고 같은 방식으로 backend 컨테이너를 바꾼다. 공개가 12-25까지 이어지므로 올린 채 두지 않는다.

### 3.4 장애가 나면

1. 제공자 장애 Slack 알림이 오면 제공자 상태와 설정을 확인한다.
2. 고친 뒤 장애 동안의 창에 쌓인 받는 곳·IP 카운터만 지운다([ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "인증 메시지 발송 한도", 스크립트의 `destination`·`ip`·`ip-email` 종류). 서버 전체 카운터(`total-phone`·`total-email`)는 지우지 않는다. 이미 부른 발송을 센 값이라, 지우면 SMS 하루 상한과 Resend 하루 할당량을 넘길 수 있다. 명령은 [backend README "가입 한도 카운터 관리"](../../backend/README.md#가입-한도-카운터-관리)를 따르되, 시연 서버(ElastiCache)에서는 이 스크립트를 쓸 수 없다. 스크립트가 로컬 Compose의 `redis` 컨테이너(`docker compose exec redis redis-cli`)에만 붙고 원격 호스트·TLS·AUTH로 붙는 길이 없다. 원격 TLS 접속을 넣기 전(도구는 NSU-151·152나 별도 이슈)에는 카운터가 창이 끝나며 저절로 사라지기를 기다린다. 그동안 그 받는 곳·IP의 가입은 막힌다.
3. 시연 중이면 미리 가입해 둔 팀 계정으로 넘어간다. 그 밖의 상황은 대본의 "예비 경로"를 따른다.

Redis가 멈추면 가입·인증 발송·본인확인·행사 추천 생성·즉시 추천이 `503`이고 로그인은 된다. 즉시 추천의 응답은 `503 RATE_LIMIT_UNAVAILABLE`이다(NSU-122 `recommendation_generation/01` 7.1, PR #332).

Redis를 다시 시작하면 Refresh Token, 진행 중인 가입, 요청·발송 한도 카운터가 모두 사라진다(영속화를 끈다, D1. 전체 목록은 [ADR demo_environment/01](../adr/demo_environment/01_demo_redis_without_persistence.md)). 사용자는 다시 로그인하고 가입은 처음부터 한다. 새 인증 코드는 그 채널의 다음 창까지 보내지 않는다(아래 절차). 시연 중에는 Redis를 다시 시작하지 않고 대본의 "예비 경로"를 따른다.

#### Redis 재가동 절차

Redis를 켤 때(첫 배포, 장애 뒤, 의도한 재시작)는 아래 순서를 따른다. 서버의 하루 발송 카운터가 0부터 다시 시작하기 때문이다. 아직 실행해 보지 않았다.

1. backend를 멈춘다. 3에서 다시 켤 때까지 서비스가 멈춘다.
2. Redis를 켜고 재가동 표지 키를 만료 없이 넣는다(`SET ops:restart-marker 1`).
3. 환경 파일을 두 발송 채널을 끈 설정(`RESEND_ENABLED=false`, `SOLAPI_ENABLED=false`)으로 다시 만들고 backend 컨테이너를 새로 만들어 켠다(인수 없는 `deploy-backend.sh`가 `--force-recreate`로 한다. `restart`만 하면 발송이 켜진 채 올라온다). 인증 코드 발송은 `503`이다. 이 동안의 발송 시도가 쌓이면 제공자 장애 알림이 올 수 있다(코드로 읽었고 실행하지 않았다).
4. 채널마다 3의 시각 뒤에 처음 시작하는 창(문자는 0시, 이메일은 09:00 KST)이 오면 환경 파일에서 그 채널을 켜고 같은 방식으로 컨테이너를 바꾼다.

예외는 하나다. 첫 배포이고 이 서버에 인증 코드를 한 번도 요청한 적이 없으면, 3에서 원래 설정으로 켜고 4는 하지 않는다. 요청한 적이 없다고 확실히 말할 수 없으면 예외로 보지 않는다.

남은 발송 수를 계산해 다시 열지 않는다. 서버 전체 한도는 접수된 발송뿐 아니라 제공자에 닿은 거절과 결과를 모르는 호출도 센다([가입 계약 §1.2](../api/signup-terms-and-send-limits.md)). 제공자 대시보드에서 그 수를 모두 볼 수 있는지는 확인하지 않았다.

`EXISTS ops:restart-marker`가 0이면 이 절차를 거치지 않은 재시작이 있었던 것이다. 1번부터 한다.

### 3.5 공개 기간 운영(12-12~12-25)

- 알림과 장애를 볼 사람: **결정 필요.** 발송 80% 알림과 제공자 장애 알림이 `#dev`에 온다. 12-25(금)는 공휴일이다.
- 즉시 추천 장애: AI 지연·오류나 남용이 시연을 방해하면 위의 "알림과 장애를 볼 사람"이 판단해 nginx에서 `/api/v1/instant-recommendations`만 `503`으로 막는다(NSU-122 `recommendation_generation/01` Rationale 3·4, 2026-12-03 사용자 결정, PR #332). 같은 설계는 막는 동안 화면(NSU-126, 미구현)이 "지금은 추천을 만들 수 없어요"로 안내하게 한다. 서버는 닫지 않고 가입과 행사 열람은 계속 연다. 설정은 NSU-151·152가 맡는다. 막은 뒤 그 경로가 `503`이고 요청이 앱에 닿지 않으며 다른 API가 응답하는 것을 본다. 원인이 없어지면 설정을 되돌리고, 검증 범위 안의 조건으로 찾아 시연 곡 카드가 1건 이상 나오는 것을 본다. 후보 곡이 없으면 AI를 부르지 않고도 `200`과 빈 목록이라 상태 코드만으로는 회복을 알 수 없다. 응답이 `503 RATE_LIMIT_UNAVAILABLE`이면 AI가 아니라 요청 한도 확인이 실패한 것이다. backend의 로그로 가른다. `요청 한도 확인용 Redis를 쓸 수 없어 장애 동작으로 바꾼다`가 남았고 그 뒤에 `요청 한도 확인용 Redis를 쓸 수 있게 되어 Redis로 센다`가 없으면 Redis 장애이므로 이 차단이 아니라 §3.4를 따른다. Redis 장애 상태가 아니고 `요청 한도 확인 실행기가 가득 차거나 대기가 끊겨`로 시작하는 로그가 있으면 backend 과부하이므로 Redis를 다시 시작하지 않는다. 즉시 추천 요청이 몰린 것이 원인이면 이 차단을 쓴다.
- 문자 비용: 서버 전체 SMS는 하루 300회라 14일 동안 카운터가 사라지지 않았을 때 최대 4,200건이다(ADR 02 "Redis"가 받아들인 노드 교체 뒤 감시가 알아채기 전의 추가 발송은 이 값에 들어 있지 않다). SOLAPI 공개 단가(월 1만 건 미만은 건당 18원, VAT 별도, [단가표](https://solapi.com/guides/tiered-pricing) 2026-07-31 수정본)로는 75,600원(VAT 별도)이다. 실제 상한은 충전 금액이고, 충전은 사람 승인이다(S9).
- IP 하나는 시간당 20회까지 보낼 수 있어, 15시간이면 SMS 하루 한도를 채운다. 그러면 그날 모든 가입이 막힌다.
- 삭제 요청: 처리방침의 창구로 온 요청은 NSU-129 담당자가 10일 안에 처리한다. 지우는 절차는 공개 전에 [초기화 runbook](./demo_reset.md)에 더한다(곡과 추천 결과의 테이블은 `main`의 V19·V20이다). 탈퇴 기능(NSU-167)이 배포에 있으면 탈퇴 API를 쓸 수 없는 회원의 요청은 [운영자 탈퇴 절차](./account_withdrawal.md)로 처리한다. 탈퇴 기능이 배포에 없을 때의 탈퇴 요청은 [초기화 runbook의 순서](./demo_reset.md#창구로-받은-탈퇴-요청)를 따른다.
- AI 분석 동의의 창구 철회(처리방침 7번)는 [AI 분석 동의 창구 철회 runbook](./ai_consent_withdrawal.md)(NSU-201, PR #330)의 절차로 한다.
- 곡 권리 중단 요구(SSOT `RIGHTS-161`)는 신고 대응 기능(NSU-104)이 없으므로 §3.6 순서로 사람이 처리한다.
- 12-25 밤에 접속을 다시 팀만으로 닫는다. 데이터는 초기화 날짜까지 남으므로 처리방침과 요청 메일은 계속 볼 수 있어야 한다. 같은 주소 `/privacy`가 자격 없는 기기에 정적 안내 한 페이지를 낸다. 나머지 화면과 `/api`는 팀 자격이 있는 기기만 접속한다.
  - 안내 페이지는 닫을 때 배포돼 있던 처리방침 화면의 문구(요청 메일 포함)를 옮긴 HTML 파일 하나다. 스크립트와 외부 자원을 부르지 않는다. 문구는 NSU-129 담당이 옮기고 서버 설정은 NSU-151·152가 맡는다.
  - 한 번 연 서버를 공개 기간 중에 다시 닫을 때도 같다. 이 페이지는 초기화 때 서버와 함께 사라진다.
- 접속 제한을 걷는 실행(§4 "여는 순서" 5번)과 12-25 밤에 다시 닫는 실행: 강석윤 님, 예비 김동엽 님(ADR 02 "팀 전용 접속"). 닫은 뒤에는 팀 밖 기기에서 `/privacy`에 처리방침과 요청 메일이 보이고, 첫 화면과 `/api`에는 닿지 않는 것을 본다.
- 초기화 날짜: 졸업 작품 최종 평가 다음 날과 2026-12-26 중 늦은 날이다(2026-12-03 11:51 사용자 결정, 지휘 세션 전달, ADR [identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "외부 가입 데이터 삭제"). 평가가 일러도 공개 기간에는 서버를 지우지 않는다. 평가 일정은 미정이다.
- 서버를 끄는 시점: **미정**. 2026-12-03에 사용자가 시연이 끝나면 서버를 끄겠다고 했고 시점은 정하지 않았다(지휘 세션 전달. 원문: "시연이 끝나면 서버를 끌 겁니다.", "서버를 끄는 시점: 미정"). 정해지기 전에는 위 순서대로 초기화 날짜까지 서버를 둔다. 시점을 정할 때 멈추기(데이터가 남음)인지 지우기(초기화)인지, `/privacy` 정적 안내를 둘 곳, 꺼 둔 동안 받은 열람·정정·삭제 요청의 처리, 초기화 날짜를 함께 정한다.

### 3.6 곡 권리 중단 요구 처리(NSU-104 전)

SSOT `RIGHTS-161`의 중단 요구를 받으면 사람이 곡을 중단한다. 허락 만료·철회 알림과 아티스트의 이용 종료 요청도 같은 순서로 멈춘다([music_upload/02](../adr/music_upload/02_music_rights_documents.md) 6절 3단계). 계정의 AI 추천을 끄는 것으로 대신하지 않는다. 그 계정의 AI 추천을 다시 켜면 신고된 곡도 돌아오기 때문이다.

곡의 중단 시각 칸 `music.suspended_at`은 `main`의 V19에 있고, 앱에서 이 칸을 쓰는 기능은 NSU-104다(NSU-89 ADR `music_upload/04` §4, PR #323). 행사 추천(PR #321)과 즉시 추천(NSU-122, PR #332)은 중단 시각이 있는 곡을 후보와 응답에서 뺀다. AI 서버로 음원을 보내는 음원 등록(PR #335, 보내기 전 동의 확인은 NSU-201 PR #330)은 `main`에 있고 중단 곡을 보내지 않는다. 다시 보기(NSU-86)도 중단 곡을 빼도록 정해져 있고 아직 `main`에 없다([추천 필수 조건 ADR](../adr/recommendation_eligibility/00_eligibility_rules.md)). NSU-104 전에는 사람이 이 칸을 채운다. 아래 SQL은 배포한 마이그레이션의 칼럼 이름과 대조한 뒤 쓴다.

**입력값 확인.** 신고 내용은 믿을 수 없는 입력이다. 값은 SQL 문장에 붙여 넣지 않고 `\set` 변수로 넘긴다([외부 계정 삭제 runbook](./external_account_takedown.md)과 같은 방식).

- 곡 id와 아티스트 id는 UUID(`8-4-4-4-12`자리, 영문자·숫자·`-`만)인지 눈으로 확인한 뒤 `\set` 줄에 붙인다. 이 확인은 건너뛰지 않는다.
- `\set` 줄은 psql 슬래시 명령이라 값에 작은따옴표(`'`)나 역슬래시(`\`)가 있으면 뒤의 글자가 새 명령(셸 실행 `\!` 포함)이 될 수 있다. 하나라도 보이면 붙이지 않고 조회도 하지 않는다. `\set` 줄 끝에는 주석을 달지 않는다.
- 2번의 아티스트 id는 1번 조회 결과에서 옮긴다. 신고에 적힌 값을 쓰지 않는다.
- 신고에 곡 id가 없으면 담당자가 `SELECT id, artist_id, title, created_at FROM music WHERE deleted_at IS NULL ORDER BY created_at;`의 결과에서 찾는다. 신고의 글자는 SQL에 넣지 않는다.

1. 신고된 곡과 같은 파일의 곡 행을 찾는다. 결과가 0행이면 그 id의 곡이 없는 것이므로 신고자에게 다시 묻는다.

   ```sql
   \set ON_ERROR_STOP on
   \set music_id '00000000-0000-0000-0000-000000000000'

   SELECT id, artist_id, suspended_at, deleted_at, encode(upload_sha256, 'hex') AS sha256
   FROM music
   WHERE upload_sha256 = (SELECT upload_sha256 FROM music WHERE id = (:'music_id')::uuid);
   ```

2. 신고된 곡과 같은 아티스트의 같은 파일 행을 한 행씩 중단한다. 다른 아티스트의 행은 요구가 그 곡도 가리키는지 확인해, 가리키면 같은 방법으로 중단한다. 함께 중단하지 않는 것은 다른 아티스트의 같은 파일이 진짜 권리자의 것일 수 있기 때문이다([music_upload/01](../adr/music_upload/01_music_rights_verification.md)). 잠금 순서와 잠금 키는 곡 쓰기와 같다(`music_upload/04` §5). 키의 아티스트 id를 `::uuid::text`로 바꾸는 것은 서버가 만드는 키와 같은 글자(소문자, 하이픈)로 맞추기 위해서다.

   ```sql
   \set ON_ERROR_STOP on
   \set music_id '00000000-0000-0000-0000-000000000000'
   \set artist_id '00000000-0000-0000-0000-000000000000'

   BEGIN;
   SET LOCAL lock_timeout = '3s';
   SELECT 1 FROM users WHERE id = (:'artist_id')::uuid FOR SHARE;
   SELECT pg_advisory_xact_lock(hashtextextended('music:' || (:'artist_id')::uuid::text, 0));
   UPDATE music SET suspended_at = now()
   WHERE id = (:'music_id')::uuid AND artist_id = (:'artist_id')::uuid AND suspended_at IS NULL;
   COMMIT;
   ```

   `COMMIT` 앞에 `UPDATE 1`이 보이면 곡 하나를 중단한 것이다. `UPDATE 0`이면 아무것도 바뀌지 않았다. 두 id가 1번 결과의 같은 줄에서 왔는지, 이미 중단된 행인지 1번 조회로 확인한다. 잠금을 3초 안에 얻지 못하면 오류로 끝나고 아무것도 바뀌지 않으므로 다시 실행한다.

3. 1번 조회를 다시 실행해 중단한 행의 `suspended_at`이 찬 것을 본다. 1번 뒤에 올라온 같은 파일의 행도 이 결과에 보인다. `suspended_at`이 빈 행 가운데 2번의 중단 대상(신고된 곡과 같은 아티스트의 행, 요구가 가리키는 다른 아티스트의 행)이 있으면 그 행에 2번을 적용하고 다시 조회한다.
4. 곡 id, 아티스트 id, 파일 SHA-256, 중단 사유(권리 신고 / 허락 만료·철회 / 아티스트의 이용 종료 요청), 권리 신고면 권리를 소명하는 자료의 유무, 신고·알림·요청을 받은 시각, 중단한 시각, 알려 온 사람과 아티스트에게 알린 시각을 기록한다. 알리는 일은 사람이 한다. 알려 온 사람의 연락처가 들어가므로 기록의 보관 장소와 파기는 [초기화 runbook "창구 요청 기록"](./demo_reset.md#창구-요청-기록)을 따른다.
5. 반복 침해 계정을 정지한다(`RIGHTS-161` ⑤).
   - 기준 수, 집계 기간, "중단 확정"의 뜻은 NSU-104가 정한다. 허락 만료·철회나 이용 종료 요청으로 멈춘 것을 집계에 넣을지도 NSU-104가 정한다([music_upload/02](../adr/music_upload/02_music_rights_documents.md) "남은 결정" 1·4). 그 전의 시연 서버는 아래 값을 쓰고, NSU-104가 다시 정한다. 확정 1건이면 정지하는 기준은 2026-12-03 사용자 결정이다(지휘 세션 전달). 확정의 뜻(무응답 7일 포함)은 그 결정에서 바꾸지 않은 값이다. 아래 세는 중단의 범위도 2026-12-03 사용자 결정이다(지휘 세션 전달. 소명 자료가 붙은 권리 신고만 세는 권장안을 묻자 답한 원문: "권장사항으로"). 자료 없는 신고 한 건과 7일 무응답만으로 계정의 곡이 모두 추천에서 빠지지 않게 하려는 것이다.
     - 세는 중단: 4번의 중단 사유가 권리 신고이고 그 신고에 권리를 소명하는 자료가 붙은 것만 센다. 그 밖의 중단은 NSU-104가 정하기 전까지 세지 않고, 그 때문에 계정을 정지하지 않는다.
     - 확정: 올린 Artist가 재개를 요구하지 않겠다고 했거나, 올린 Artist에게 알린 날부터 7일 안에 재개 요구가 없거나, 재개 요구에 신고자가 소송 제기를 알려 재개하지 않게 된 때다.
     - 기준: **확정 1건이면 정지**한다. 집계 기간은 두지 않는다.
   - 세는 중단이 확정되면 4번 기록에 확정 시각을 더하고 그 아티스트의 확정 건수를 센다. 확정한 곡이 뒤에 정식 절차로 재개되면 건수에서 빼고, 그 건 때문에만 정지한 계정은 `ACTIVE`로 되돌린다.

   ```sql
   \set ON_ERROR_STOP on
   \set artist_id '00000000-0000-0000-0000-000000000000'

   UPDATE users SET status = 'SUSPENDED', updated_at = now()
   WHERE id = (:'artist_id')::uuid AND role = 'ARTIST' AND status = 'ACTIVE';
   ```

   - `UPDATE 1`이면 정지했다. 정지한 계정의 곡은 추천 후보에서 모두 빠진다(추천 필수 조건의 계정 `ACTIVE`, NSU-201 설계의 판정 뷰도 같다). `UPDATE 0`이면 아티스트 계정이 아니거나 이미 `ACTIVE`가 아니다.
   - 이미 발급한 Access Token은 수명이 끝날 때까지 인증을 통과한다.

NSU-104 전까지 지키는 것과 남는 한계:

- `suspended_at`은 정식 재개 절차([music_upload/01](../adr/music_upload/01_music_rights_verification.md)의 신고 대응 ④ 소명하면 재개)를 사람이 밟은 때에만 비운다. 한 곡에 중단 사유가 둘 이상이어도(예: 권리 신고와 허락 철회) 중단 시각 칸은 하나다. 그래서 이미 중단한 곡에 새 사유가 오면 2번이 `UPDATE 0`이어도 4번 기록을 새로 남기고, 비우기 전에 창구 기록에서 그 곡의 사유를 모두 찾아 하나라도 남아 있으면 비우지 않는다. 예외는 §4의 공개 전 확인에서 시험으로 넣은 중단과 정지다. 시험한 곡 id와 계정을 적어 두고, 확인 뒤 창구 요청 기록에서 그 곡과 계정의 사유를 찾아(NSU-129 담당) 시험 말고 다른 사유가 없는 것만 되돌린다. 곡은 2번 SQL의 `UPDATE`를 `SET suspended_at = NULL`과 `suspended_at IS NOT NULL`로 바꿔 비우고, 정지한 시험 계정은 `ACTIVE`로 되돌린다.
- 계정 상태도 같다. 칸은 하나인데 정지 사유는 여럿 겹칠 수 있다. 계정을 `ACTIVE`로 되돌리기 전에는 창구 요청 기록에서 그 계정의 남은 사유(남은 확정 건, 처리 중인 [창구 탈퇴 요청](./demo_reset.md#창구로-받은-탈퇴-요청) 등)를 모두 찾고, 하나라도 있으면 되돌리지 않는다. 창구 기록은 NSU-129 담당만 보므로 되돌리기는 NSU-129 담당이 확인한 뒤에 한다.
- 팀은 중단한 파일을 다시 올리지 않는다. (아티스트, 파일 SHA-256) 중단 기록 표는 NSU-104가 만들어서, 그 전의 서버는 곡을 지운 뒤의 재업로드도 막지 않는다. 다른 아티스트의 같은 파일은 NSU-104 뒤에도 서버가 막지 않는다(music_upload/01). 시연 서버에 올릴 수 있는 계정은 팀 계정뿐이라(NSU-158) 팀이 다른 시연 계정으로도 올리지 않는다.
- 이 절차는 이미 AI 서버가 받아 분석 중인 음원을 멈추지 못한다. `suspended_at`이 차면 그 곡이 추천 후보에서 빠지고(PR #321), 새 음원 전송이 막힐 뿐이다([ADR music_upload/06](../adr/music_upload/06_ai_audio_registration.md)의 전송 게이트, PR #335). 신고 대응 ②는 AI 분석까지 즉시 중단이므로([music_upload/01](../adr/music_upload/01_music_rights_verification.md)), 음원 등록(S14)이 켜져 있으면 중단한 곡 id를 AI 담당에게 알려 진행 중인 분석을 멈춰 달라고 요청하고 요청 시각과 답을 4번 기록에 더한다. 곡 id 밖의 신고 내용과 알려 온 사람의 정보는 보내지 않는다. AI 서버가 진행 중인 분석을 멈출 수 있는지와 요청을 받는 방법은 정해지지 않았다(미정). 이 상태로 외부에 여는 것은 사용자가 승인한 예외이고, 중단 방법 확인은 §4의 공개 시작 조건에 넣지 않는다(2026-12-03 20:36 사용자 결정, 지휘 세션 전달. 곡 id로 중단을 요청하고 방법은 미정으로 두는 안 (가)와 중단 방법 확인을 공개 조건으로 올리는 안 (나) 가운데 고른 원문: "129 가"). 허락 철회·이용 종료의 원본·분석 데이터 삭제 기한은 NSU-104·NSU-63이 정한다([music_upload/02](../adr/music_upload/02_music_rights_documents.md) "남은 결정" 4).
- 이 절차는 이미 발급한 재생 주소를 끊지 못한다. 권리 신고로 중단한 곡은 발급한 주소도 바로 쓸 수 없어야 한다([API 02](../api/02_recommendation_trust_and_new_artist.md) §2.5, 2026-11-05 결정). 그래서 재생 스위치(§2.4 S15)는 그 방법(NSU-104)이 배포된 뒤에 켠다(§4). 스위치가 꺼진 배포에는 재생이 없다. 예외: 시연 서버에서는 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)에만 NSU-104 없이 스위치를 켜 두고, 시연이 끝난 뒤(12-19 이후) 끈다(2026-12-13 사용자 결정, 기간은 같은 날 밤 결정, 끝과 켜는 때는 2026-12-14 사용자 결정). 켜 있는 동안 권리 신고나 이용 허락 만료·철회 통지로 곡을 중단하면 이 절의 중단 절차와 함께 스위치를 바로 끈다. 끈 설정이 모든 인스턴스에 반영된 뒤 11분(서명 기간 상한 10분 + 여유 1분)이 지나면 살아 있는 주소가 없다. 그 11분 동안 중단한 곡의 발급된 주소로 음원을 받을 수 있는 것은 이 예외가 받아들인 한계다.
- 곡 목록·재생 API는 2026-12-03 `main`(PR #321·#323 머지)에 없다. 다른 사람의 곡 정보를 내는 경로는 `POST /api/v1/events/{eventId}/recommendations`이고, 중단한 곡은 후보와 응답에서 뺀다. AI를 기다리는 사이에 중단한 곡은 저장 행에는 남고 응답에서 빠진다. 배포에 곡 목록이나 다른 재생 경로가 생기면 그 경로가 중단된 곡을 빼는지 본다. 곡 재생 주소 API(행사 추천 NSU-87, 즉시 추천 NSU-219)는 스위치(§2.4 S15)가 꺼져 있으면 주소를 내지 않고, 켜져 있으면 중단한 곡을 `404 MUSIC_NOT_FOUND`로 뺀다([ADR recommendation_generation/03](../adr/recommendation_generation/03_event_recommendation_playback.md) D6, [04](../adr/recommendation_generation/04_instant_recommendation_playback.md) D1).

## 4. 서버를 외부에 열기 전(공개 시작 조건)

원본은 [ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "공개 시작 조건"이다. 아래 표와 함께, 배포에 들어간 기능에 해당하는 §2의 요구가 모두 "결과" 칸까지 차 있어야 연다. 확인 근거가 없는 항목이 있으면 열지 않는다.

| 조건 | 맡은 곳 | 2026-12-03 상태 |
|---|---|---|
| 공개 쓰기 차단 | NSU-158 | 구현됨, 배포 확인 전. 확인: 모든 비-GET 라우트를 나열해 허용 목록 밖 계정으로 부르는 자동 테스트([ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md) "시연 기준")를 배포 커밋에서 실행해 통과한 결과를 남긴다(2026-12-03 `main`의 CI는 전체 테스트를 돌리지 않는다). 그 설정이 배포에 먹었는지는 접속 제한을 걷기 전에 아래 "여는 순서" 4번으로 본다. 걷은 직후의 6번은 이 칸을 채우는 조건이 아니라 연 뒤의 재확인이고, 실패하면 다시 닫는다 |
| OAuth `state`를 시작 브라우저에 묶기 | NSU-142, 배포 설정 N1~N3 | 구현 머지, 배포 확인 전 |
| 발송 한도, 세션 생성·OAuth·로그인 요청 제한, 80% 알림 | NSU-123, 설정 S6 | 구현 머지, 배포 확인 전 |
| 본인확인 요청 제한 | NSU-105, NSU-177(PR #320) | 구현 머지, 배포 확인 전 |
| Redis `maxmemory`·`noeviction`, 영속화 끔, 접근 통제 | D1·D3 | 확인 전 |
| 신뢰 프록시의 클라이언트 IP, 직접 접근 차단, OAuth HTTPS redirect | N2·N3 | 확인 전 |
| 서버 로그에 OAuth `code`·`state`·결과 코드, 입력값, 비밀 값이 남지 않음([logging ADR](../adr/logging/00_structured_logs_and_request_id.md) Decision 9) | NSU-151·152, 설정 L1~L4 | 확인 전 |
| 허용 목록 계정의 무작위 비밀번호 | A2 | 회차 시드 구현(16자 이상만 받는다), 시연 서버에서 실행 전, 추천 곡 계정 없음 |
| 개인정보 약관과 동의 저장 | 저장은 NSU-123, 약관 문구는 NSU-129, 가입 화면은 이성범 님(NSU-129 요청) | 설계([ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md)). 가입 화면의 필수 약관 동의는 PR #339가 고쳤고 배포 커밋에서 확인 전(§3.1). 회차 시드는 새로 만드는 계정에 필수 약관 동의를 기록한다 |
| 열람·정정·삭제 요청 창구(처리방침) | 문구와 처리는 NSU-129, 화면은 이성범 님 | 초안(ADR demo_environment/00 부록 B), 화면 미구현. 창구 메일 `<처리방침 창구 메일>`은 결정 대기. 자리표시자 확인은 F3 |
| 초기화 날짜 | NSU-129 | 규칙은 정했다(§3.5). 평가 일정이 미정이라 `<초기화 날짜>`를 아직 못 채운다. 채워야 열 수 있다 |
| [초기화 runbook](./demo_reset.md) | NSU-129 | 초안. 공개 전에 그 문서의 "공개 전에 해 둘 것"(삭제 요청 한 건을 지우는 절차, AI 서버의 삭제 방법과 실행자, 창구 요청 기록을 둘 곳 포함)을 채운다 |
| 시연 환경 배너 | 이성범 님(NSU-129 요청) | 설계(ADR demo_environment/00 5번), 미구현. 배너에 이 서버의 곡이 AI 생성 시연 음원이라는 문장을 더한다 |
| 저장한 프로필은 만든 계정에서만 보인다([ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 8절). 처리방침 9번이 이것을 전제한다 | 이성범 님(NSU-129 요청) | PR #337(NSU-210, 2026-12-05 `main`)이 반영했다(실행하지 않음). 확인: 배포 후보의 한 브라우저에서 A 계정이 프로필을 고치고 로그아웃한 뒤 게시판에 새 글을 쓰고, 같은 역할의 B 계정으로 로그인한다. 새 글의 작성자와 B의 표시 이름·프로필 입력에 A의 값이 없다 |
| 처리방침 7번의 철회 방법이 실제와 같음: AI 추천 스위치 화면이 배포됐거나, 7번의 스위치 문장을 창구 요청 철회로 바꾼 화면이 배포됐다 | 이성범 님(스위치 화면은 NSU-201 요청) | 스위치 화면 미구현(§3의 화면 대안) |
| 처리방침의 재생 문장이 배포와 같음: 재생 스위치(§2.4 S15)가 꺼져 있고 재생 기록(`audio_url_issuances`)에 행이 없으면 2번의 재생 기록 표와 4번의 원본 재생 주소 문장이 없고, 스위치가 켜져 있거나 기록이 있으면 둘 다 있다. 앱 버전과 관계없다(재생이 없는 버전으로 되돌려도 표와 기록은 남는다)([ADR demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md) 부록 B) | 이성범 님(NSU-129 요청) | 화면 미구현. 확인: 배포 후보의 `/privacy`를 S15 값과 재생 기록 행 유무(`SELECT EXISTS (SELECT 1 FROM audio_url_issuances)`, 표가 없으면 행 없음)에 대조한다. 켜기 전에는 4번 문장의 받는 사람에 즉시 추천으로 그 곡을 받은 행사 관계자(받은 뒤 24시간 안)도 들어 있는지 본다 |
| 등록부 대조 배지의 출처 구분(`DEMO` 등록부를 켤 때, S5) | 이성범 님(NSU-89 설계 요청) | 미반영. 2026-12-03 `main`의 `verification-badge.js`는 가상 등록부 일치도 "실명 일치"로 보인다 |
| 검색창 즉시 추천의 배포(곡이 실제로 나옴)와 요청 제한 | NSU-122(화면 NSU-126: 이성범 님에게 12-10 기한으로 요청, 2026-12-03 사용자 지시·지휘 세션 전달), 아래 "즉시 추천의 배포 기준" | 공개 필수(2026-12-03 사용자 결정). API는 PR #332(2026-12-05 머지), 화면(NSU-126)과 곡이 실제로 나오는지는 아래 기준으로 본다 |
| 추천 생성 API의 사용자 잠금. 즉시 추천을 담은 배포에 행사 추천 생성 API가 함께 들어간다(S10) | NSU-88 | PR #329 머지(2026-12-05, main 0331cb7b). 배포 커밋에 잠금이 있어야 한다 |
| 탈퇴를 마친 계정의 기존 Access Token으로 API를 쓰지 못한다. 탈퇴 API(NSU-167)가 배포에 들어가면 그 차단 검사([authentication/02](../adr/authentication/02_account_withdrawal.md) D3)가 같은 배포에 있다. 들어가지 않으면 창구 탈퇴를 [초기화 runbook의 순서](./demo_reset.md#창구로-받은-탈퇴-요청)로 처리한다 | NSU-167, 창구 처리는 NSU-129 | NSU-167이 배포 커밋에 있는지 먼저 본다. 번호는 바뀔 수 있으므로(지금은 V36) 파일 이름이 아니라 후보의 `backend/src/main/resources/db/migration/`에 DB 함수 `withdraw_account`를 만드는 마이그레이션이 있는지(`grep -l withdraw_account backend/src/main/resources/db/migration/*.sql`)로 본다. 확인: 배포 후보에서 시험 EVENT_PARTNER 계정의 토큰을 미리 받아 두고 그 계정을 탈퇴 처리한다. 처리를 마친 직후 그 토큰의 즉시 추천 요청이 `401`이다. 창구 순서면 1단계 직후 로그인과 토큰 재발급이 거절되는 것도 본다 |
| 곡 권리 중단 요구를 받을 담당자·연락처의 서비스 공지(SSOT `RIGHTS-161`) | 담당 결정 필요, 화면은 이성범 님 | 미정. 요구를 받은 뒤의 처리는 §3.6. 확인: 배포 후보에서 같은 추천 곡 아티스트의 곡 두 개(A5, 모자라면 하나 더 올린다)가 즉시 추천 결과에 함께 나오게 한 뒤 그중 하나를 §3.6으로 중단한다. 중단한 곡만 빠지고 다른 곡은 남는다. 그 계정의 AI 추천을 껐다 켠 뒤에도 같다. 확인 뒤 시험 중단은 푼다(§3.6의 시험 예외) |
| 반복 침해 계정 정지(SSOT `RIGHTS-161` ⑤, §3.6 5번) | NSU-129. 세는 사유, 기준 수, 확정의 뜻은 NSU-104 | 기준 수(확정 1건이면 정지)와 세는 중단의 범위(소명 자료가 붙은 권리 신고)는 2026-12-03 사용자 결정이다. 배포 후보 확인 전. 확인: 배포 후보에서 시험 아티스트 계정을 §3.6 5번 SQL로 정지하면 그 계정의 곡이 모두 즉시 추천 결과에서 빠진다. 확인 뒤 `ACTIVE`로 되돌린다 |
| 재생 스위치(§2.4 S15)를 켜면, 권리 신고로 중단한 곡은 이미 발급한 재생 주소로도 음원을 받을 수 없다([API 02](../api/02_recommendation_trust_and_new_artist.md) §2.5·§8.6). §3.6의 SQL만으로는 채우지 못한다 | NSU-104(끊는 방법), NSU-87(스위치), 확인은 NSU-129 | 2026-12-03 `main`에 재생이 없다. 스위치를 한 번도 켜지 않았거나, 스위치를 끈 설정이 모든 인스턴스에 반영된 뒤 11분(서명 기간 상한 10분 + 여유 1분)이 지났으면 해당 없음(2026-12-12 공개 배포는 끈다). 스위치를 켠 적 있는 배포를 NSU-104가 없는 버전으로 되돌릴 때는 먼저 스위치를 끄고 이 11분이 지난 뒤 되돌린다. 재생 기록(`max(expires_at)`)으로 판단하지 않는다(주소를 받은 회원이 탈퇴하면 기록은 지워져도 주소는 살아 있다). 예외(2026-12-13·12-14 사용자 결정): 시연 서버는 시연 기간(2026-12-14 결정 뒤 첫 배포부터 스위치를 끄는 날까지. 끄는 날은 12-19 이후)에만 NSU-104 없이 켜고, 끝난 뒤(12-19 이후) 끈다. 이 행은 시연 기간 동안 채워지지 않은 채로 둔다. 시연 기간 동안 이 행의 기록은 "예외 적용 중(시연 서버의 시연 기간 재생 한정)"으로 적는다. 이 예외는 S15의 시연 서버 스위치 켜기에만 적용되고, 이 절의 다른 행과 다른 공개 판단을 면제하지 않는다. 시연 서버 밖이나 시연 기간 뒤에 재생을 켠 채 공개하려면 이 행을 채워야 한다(NSU-104). 시연을 마치고 끈 설정이 모든 인스턴스에 반영된 뒤 11분이 지나면 "해당 없음"으로 돌아온다. 끈 시각을 남겨 둔다(NSU-104 없는 버전으로 되돌릴 때 이 시각을 쓴다) |
| AI 생성 음원 예외의 팀 의견 확인(3단계 업로드, 추천 곡) | NSU-129 | 2026-12-03 사용자 결정: 공개해도 AI 생성 시연 음원을 유지하고 다른 의견이 있는지 `#dev`에서 받는다. 추천에 나올 곡도 AI 생성 시연 음원으로 채운다(11:47). 의견 기한(12-05), 기한까지 반대가 없으면 확정하는 방식, 추천 곡까지 함께 의견을 받는 것은 지휘·설계 세션이 정했다. 반대가 있으면 다시 정한다. 확정을 [ADR 00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md#3단계에서-a는-ai-생성-시연-음원을-일반-업로드로-올린다)에 적으면 채워진다 |

**즉시 추천의 배포 기준.** 곡이 실제로 나와야 배포한 것으로 본다(2026-12-03 11:35 사용자 결정, 지휘 세션 전달). API나 화면만 배포된 상태는 조건을 채운 것이 아니다.

- 확인: 허용 목록에 없는 EVENT_PARTNER 계정(외부 방문자와 같은 계정)이 화면(NSU-126)에서 곡 카드를 1건 이상 받는다. 카드의 곡 제목은 "AI 생성 시연 음원"으로 시작한다. 계정별 횟수 제한은 한도를 아직 쓰지 않은 새 계정으로 따로 본다. 검증 범위 안의 요청을 겹치지 않게(앞 응답을 받은 뒤 다음을) 보내면 1~10번째는 모두 `200`이고, 11번째가 `429`이며 `Retry-After`가 `1800 − E`와 10초 안에서 맞는다. E는 첫 요청을 보낸 때부터 11번째 응답을 받은 때까지 지난 초다. 값이 이보다 훨씬 작으면 1건이 돌아오는 간격이 30분보다 짧게 설정된 것이다(기본 설정은 연달아 10건, 그 뒤 30분마다 1건. 즉시 추천 설계 `recommendation_generation/01` 7.1·8.2절, PR #332). 겹쳐 보내면 같은 계정 동시 1건의 `429`(`Retry-After: 1`)가 먼저 나와 횟수 제한이 빠져도 통과해 보인다. 검증 범위 밖의 선택지는 `503`이므로 확인은 범위 안의 선택지로 한다.
- AI 추천 켜고 끄기 확인(공개 전, PR #330 리뷰에서 나와 NSU-129가 추적): 추천 곡 아티스트 계정(A5)이 AI 추천을 켜고(스위치 화면이 없으면 API 13) 올린 곡이 `ACTIVE`가 된 뒤(S14), 행사 관계자의 즉시 추천이나 추천 생성 결과에 그 곡이 나온다. 그 계정이 AI 추천을 끄면 다음 추천에서 그 곡이 빠진다. 확인 뒤 다시 켠다. 아직 실행해 보지 않았다.
- 필요한 것(Backend·화면): 즉시 추천 API(NSU-122), 화면(NSU-126, 결과 목록은 NSU-90과 함께), 곡 업로드(NSU-89), AI 추천 켜기 저장(NSU-201), 검증된 매핑 버전과 검증 범위(NSU-159), 음원 등록(NSU-63 PR-B, PR #335. 배포에 넣는 것으로 끝나지 않고 설정으로 켜야 하며, 켜려면 서버 협의 019가 Accepted이고 AI가 구현해야 한다. 서버 협의 020은 ACTIVE 통지를 켤 때만 필요하고 공개 조건이 아니다. S14).
- 필요한 것(AI 서버와 연결): 음원 등록·검색 구현(NSUAI-47·48, AI 담당), 리허설부터 12-25까지 켜 두는 AI 서버, Spring→AI 연결 설정(S10의 `RECOMMENDATION_AI_BASE_URL`, 서비스 인증은 S16과 서버 협의 023, 네트워크는 서버 협의 017 C12).
- 검증된 매핑: AI 담당은 Spring의 대조만으로는 매핑 버전을 올릴 수 없다고 답했다(2026-12-03 11:36, 지휘 세션 전달). 2026-12-03 사용자는 검증을 "매핑 버전 + 검증 범위(축마다 AI가 검증한 선택지 코드)"로 판정하기로 했다(NSU-159, 즉시 추천 설계 `recommendation_generation/01` 8.2절에 기록, AI 담당 확인 전). 범위 밖 선택지를 담은 추천 요청은 `503`이다(행사 추천도 같다). 이것은 NSU-159가 머지된 뒤의 설계다. 2026-12-03 `main`(PR #321)은 매핑 버전만 보고, 검증된 버전이 아직 없다(`KeyphraseVocabulary.VERIFIED_MAPPING_VERSION = 0`). 그래서 후보 곡이 없으면 행사 추천이 `201`과 빈 목록이고, 후보 곡이 생기면 `503`이다. 검색창은 범위 밖 선택지를 "준비 중"으로 비활성 표시한다(같은 날 사용자 결정, 화면 반영 전). 범위 값은 AI 담당 답(12-08) 뒤에 정한다.
- NSU-88(S10)은 즉시 추천 배포에도 필요하다(2026-12-03 NSU-63 설계 확인). NSU-88의 조건 자체는 행사 추천 생성 API(`POST /api/v1/events/{eventId}/recommendations`)에 걸린다. 그런데 즉시 추천(NSU-122)은 #321 위에 만들어 같은 배포에 그 API도 들어가고, #321에는 생성을 끄는 스위치가 없다. 즉시 추천은 NSU-88의 생성 잠금과 행사 추천의 생성 횟수 제한(같은 행사 1분 간격, 사용자 하루 5회, PR #321)을 같이 쓰지 않고 프로세스 안의 동시 호출 상한(같은 계정 1건, 서버 전체 4건)을 따로 두므로(즉시 추천 설계 `recommendation_generation/01`, PR #332) Backend는 1대로 띄운다. 서버 전체 4건은 AI 담당의 동시 요청 메모리 답을 받기 전의 임시값이다(그 설계의 `shortcut:`).
- 추천에 나올 곡: 팀이 올리는 AI 생성 시연 음원이다(2026-12-03 11:47 사용자 결정, A5). 시드 곡(`DEMO_SEED`)은 추천 후보가 아니고 허용 목록 밖 계정의 업로드는 NSU-158이 막기 때문이다. 방문자에게는 배너·약관의 문장과 곡 제목으로 AI 생성 음원임을 알린다.
- NSU-122(PR #332): EVENT_PARTNER만 쓰고, 첫 구현은 곡 재생 없이 곡 카드까지다.

**여는 순서.** 하나라도 아니면 열지 않거나 다시 닫는다. 12-12 09:00까지 채우지 못하면 닫아 둔 채 시연하고, 다 채우는 대로 연다(§1).

1. 위 표의 조건과 배포에 들어간 기능의 §2 요구가 "결과" 칸까지 차 있다. §3.5의 "알림과 장애를 볼 사람", 접속 제한을 걷는 사람, 12-25 밤에 다시 닫고 팀 밖 기기에서 확인하는 사람이 이름으로 정해져 있다.
2. 자리표시자를 채운 커밋을 배포한 지 30분이 지났다(F3).
3. 80% 알림을 시험한 창이 끝났다(§3.2 3번).
4. 접속 제한을 둔 채 팀 기기에서 본다. 두 계정이 각각 로그인한 뒤 같은 유효한 행사 등록 요청을 보낸다. `Idempotency-Key`는 점검할 때마다 새 UUID를 쓴다(지운 행사를 만든 키를 다시 쓰면 필터가 정상이어도 `404`다, [03 §5.3.1](../api/03_events.md#531-멱등-키)). 허용 목록에 없는 EVENT_PARTNER 시험 계정(위 "즉시 추천의 배포 기준"과 같은 종류)은 `403 DEMO_WRITE_NOT_ALLOWED`이고, 허용 목록의 EVENT_PARTNER 시드 계정은 `201`과 등록한 행사를 받는다. 시드 계정이 `403 DEMO_WRITE_NOT_ALLOWED`면 `DEMO_WRITE_ALLOWED_EMAILS`가 배포에 빠졌거나 틀린 것이다. 두 응답 중 하나라도 다르면(`401`·`500` 포함) 열지 않는다. 시드 계정으로 만든 확인용 행사는 지우고, 시험 계정의 행사가 만들어졌으면 지운 뒤 원인을 고친다.
5. 접속 제한(N5)을 걷는다.
6. 팀 밖의 기기에서 다시 본다. 가입이 된다. 허용 목록 밖 계정의 저장 요청은 `403 DEMO_WRITE_NOT_ALLOWED`다. 관리자 포트(N6), Redis(D3), API 문서 주소(N8)에는 닿지 않는다. 저장 요청이 통과했으면 다시 닫고, 만들어진 데이터를 지운 뒤 원인을 고친다.
