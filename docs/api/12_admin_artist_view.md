# 관리자 아티스트 조회 API

운영자가 아티스트 한 명의 계정 상태, 증빙 확인 기록과 그 이력, 외부 계정 연결과 그 이력을 조회하는 API다. 첫 관리자 API이므로 §1에 관리자 API 전체의 공통 규칙을 둔다. 뒤의 관리자 계약은 §1을 따르고 자기 문서에는 다른 점만 적는다.

- 구현 이슈: NSU-80(GitHub #94)
- 요구사항: SSOT v1.17.1(최종 승인) `ADMIN-094`(별도 Admin 시스템), `AUDIT-099`(감사 로그), `SEC-120`(개인정보 최소화)
- 결정 기록: [admin_system/00 관리자 인증과 아티스트 조회](../adr/admin_system/00_admin_authentication_and_artist_view.md)
- 관련 계약: [01 Trust Profile](./01_trust_profile.md) §5(관리자 조회는 별도 Admin API), [06 외부 계정 연결](./06_external_accounts.md)
- 운영 절차: [runbook 관리자 키와 접속기록](../runbook/admin_operator_keys.md)
- 공통 규칙: [00_conventions.md](./00_conventions.md). 다른 점은 §1에 적는다
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105)

> 상태: 2026-12-02 NSU-80 설계 세션이 썼다. 범위(질문 01)와 운영자 접속 조치·키 저장 위치(질문 02)는 2026-12-02 사용자가 정했다(ADR "사람이 정한 것"). 설계 리뷰 전이다.

---

## 0. 범위

- 읽기 전용 엔드포인트 3개다(§2). 이 API로 바뀌는 데이터는 접속기록(§1.5)뿐이다.
- 넣지 않는 것: 관리자 쓰기, 관리자 화면, 실명 본인확인 정보, 증빙 원본, 플랫폼 계정 ID·URL·표시 이름, 공연 결과 항목, `REPUTATION_MANIPULATION_SUSPECTED`.
- 프론트가 할 일은 없다. 관리자 화면이 없고, 운영자가 `curl`로 부른다.

## 1. 관리자 API 공통 규칙

### 1.1 포트와 네트워크

- 관리자 API는 앱의 관리자 포트로만 받는다. 관리자 포트는 `admin.server.port`(환경변수 `ADMIN_SERVER_PORT`)이고 기본값이 없다.
- 관리자 포트는 서버 루프백(`admin.server.address`, 기본 `127.0.0.1`)에만 연다. 운영자는 SSH 로컬 포트 포워딩으로 부른다(runbook).
- 앱을 컨테이너로 띄워 `admin.server.address`를 `0.0.0.0`으로 둘 때는 컨테이너의 관리자 포트를 호스트 루프백에만 게시한다(예: `-p 127.0.0.1:<관리자 포트>:<관리자 포트>`). 호스트의 모든 인터페이스(`-p <관리자 포트>:<관리자 포트>`)에 게시하지 않는다(NSU-129).
- nginx는 어떤 location에서도 관리자 포트로 요청을 넘기지 않는다. 관리자 포트 앞에는 프록시가 없다.
- 공개 포트(`server.port`)로 온 `/api/admin/**` 요청은 모두 **본문 없는 404**다. `Authorization` 헤더를 읽지 않는다. 그래서 유효한 관리자 키를 보내도 404이고 접속기록이 남지 않는다. 컨테이너가 보안 필터 전에 거절하는 요청은 예외다(§1.4).
- 포트는 요청이 들어온 소켓의 포트로 가린다. `X-Forwarded-Port`, `X-Forwarded-Host`, `Forwarded` 헤더로 바꿀 수 없다.
- 관리자 포트를 설정하지 않으면 관리자 API가 닫힌다. 공개 포트의 관리자 경로는 그대로 404다. HTTP를 끈 프로세스(`server.port`가 음수, 예: 시드)도 관리자 포트를 열지 않는다.
- 관리자 포트가 1~65535 밖이거나 공개 포트와 같으면 앱이 시작하지 않는다. 관리자 주소를 IP 주소로 해석할 수 없어도 앱이 시작하지 않는다(모든 인터페이스에 열리지 않게).
- 관리자 포트로 온 `/api/admin/**` 밖의 요청(사용자 API, `/actuator/**`, `/v3/api-docs`, `/.well-known/**` 등)은 받지 않는다. 키가 없으면 401, 유효한 키가 있으면 403이다.

### 1.2 경로와 버전

- 접두사는 `/api/admin/v1`이다. 사용자 API(`/api/v1`)와 버전을 따로 올린다. 깨지는 변경의 기준은 00 §1과 같다.
- 명명(00 §2), 응답 형태(00 §3), 시각(00 §4, `+09:00` 초 단위), 페이지네이션(00 §5), 식별자(00 §6)는 00을 따른다.
- 응답의 enum 값은 v1 안에서 늘어날 수 있다(새 플랫폼, 새 사유 등). 호출자는 모르는 값을 오류로 다루지 않는다. 필드 삭제, 타입 변경, 기존 값의 의미 변경은 `/api/admin/v2`를 연다.

### 1.3 인증

- `Authorization: Bearer nsuadm_<43자>` 헤더 하나만 받는다. 키는 운영자마다 따로 있고 공유하지 않는다.
- 쿼리 파라미터나 폼 본문에 넣은 키는 읽지 않는다(헤더가 없으면 401).
- 쿠키, 세션, CSRF 토큰, 로그인 엔드포인트가 없다. 응답에 `Set-Cookie`가 없다.
- 다음은 모두 `401 AUTHENTICATION_REQUIRED`다: 헤더 없음, `Bearer`가 아닌 방식, 형식 밖 값, 모르는 키, 만료된 키, 폐기된 키, 비활성화된 운영자의 키, 사용자 API의 JWT.
- 폐기와 운영자 비활성화는 다음 요청부터 걸린다. 키 수명은 최대 90일이다(runbook 기본 30일).
- 관리자 키는 사용자 API(`/api/v1/**`)에서 인증으로 인정하지 않는다. 인증이 필요한 사용자 API는 401이다.
- 권한은 `OPERATOR` 하나다. 운영자별 권한 범위는 없다.
- 운영자 신원은 GitHub 아이디(`^[A-Za-z0-9-]{1,39}$`)다. 증빙 감사 기록의 `operator`와 같은 형식이다.
- 형식이 맞는 키는 DB에서 조회한다. 그 조회가 DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못하면 아는 키든 모르는 키든 `503 SERVER_BUSY`와 `Retry-After: 1`이다(00 §8). 접속기록은 남기지 않는다. 형식 밖 값은 DB를 보지 않으므로 그대로 `401`이다.

### 1.4 에러 형식과 검사 순서

- 관리자 포트는 요청의 `Accept`를 보지 않는다. 성공·오류 응답은 모두 `application/json`이다. `Accept: text/html`이어도 406이 아니고, 아래 표의 상태 코드와 본문이 그대로다.
- 관리자 포트의 오류 본문은 00 §8의 `{code, message}`다. 예외는 세 가지다. 공개 포트의 404(§1.1), 관리자 키로 부른 없는 경로·메서드(아래), 컨테이너가 보안 필터 전에 거절하는 요청(아래)이다. 공개 포트의 404는 공개 포트에 관리자 API가 있다는 것도 알리지 않으려고 본문을 비운다.
- 관리자 엔드포인트는 이 순서로 검사한다. 앞에서 걸리면 뒤를 검사하지 않는다.

| 순서 | 검사 | 실패하면 |
|---|---|---|
| 1 | 들어온 포트가 관리자 포트다 | 404, 본문 없음 |
| 2 | 관리자 키 인증(§1.3) | 401 `AUTHENTICATION_REQUIRED`. 키 조회의 연결 대기는 503 `SERVER_BUSY`(§1.3) |
| 3 | 경로가 `/api/admin/**`다 | 403 `ACCESS_DENIED` |
| 4 | 접속기록 저장(§1.5) | 500 `INTERNAL_SERVER_ERROR`. 연결 대기는 503 `SERVER_BUSY` |
| 5 | 경로 변수(엔드포인트마다) | 400 `INVALID_{대상}`(00 §8, 예: `INVALID_ARTIST_ID`) |
| 6 | 쿼리 파라미터·본문 | 400 `VALIDATION_ERROR` |
| 7 | 대상이 있다 | 404 `{대상}_NOT_FOUND` |

- `403 ACCESS_DENIED`는 관리자 엔드포인트에서 정상적으로는 나오지 않는다. 관리자 보안 설정이 빠졌을 때 사용자 인증이 관리자 핸들러에 닿으면 막는 백스톱이다.
- `page`·`size`가 숫자가 아니어도 Spring 표준 `ProblemDetail`이 아니라 `VALIDATION_ERROR`다.
- 요청 본문 상한(`413`)의 자리는 00 §12가 정한다. 이 표에는 적지 않는다.
- 관리자 API는 폼 본문을 받지 않는다. 서버는 `PUT`·`PATCH`·`DELETE`의 폼 본문을 인증 전에 파싱하지 않는다([ADR request_body_limit/01](../adr/request_body_limit/01_disable_form_content_filter.md)). 그래서 잘못 인코딩된 폼 본문도 키가 없으면 401(인증 실패 WARN 한 줄은 다른 401과 같다), 관리자 키로는 405다. 공개 포트로 온 같은 요청은 §1.1대로 본문 없는 404다. `Content-Length`가 상한을 넘는 요청의 413(00 §12)은 그대로다.
- 관리자 포트의 `/api/admin/**` 중 없는 경로와 지원하지 않는 메서드는 00 §8 예외(Spring MVC 표준 4xx)를 따른다. 상태 코드(`404`, `405`)만 계약이고 본문 형식은 계약이 아니다. 키 인증(순서 2) 다음에 판정하므로 키가 없으면 401이다. 처리할 엔드포인트가 없어 접속기록을 남기지 않는다. 이 동작은 구현의 첫 테스트로 확인한다(ADR admin_system/00 "구현의 첫 테스트로 확인할 것"). 결과가 다르면 이 절을 고친다.
- `HEAD`는 Spring MVC가 같은 경로의 `GET` 핸들러로 처리한다. `GET`과 같은 상태 코드를 본문 없이 돌려주고, 접속기록을 `HEAD <경로 패턴>`으로 남긴다. `OPTIONS`는 Spring MVC 표준 응답(`200`, `Allow` 헤더)이고 상태 코드만 계약이다. 관리자 핸들러를 실행하지 않아 접속기록을 남기지 않는다. 둘 다 키 인증(순서 2)을 먼저 한다.
- 컨테이너가 보안 필터 전에 거절하는 요청은 이 절의 상태 코드 표 밖이다. Tomcat이 막는 `TRACE`와, Spring Security firewall이 막는 비정규 경로(`;`, 인코딩된 `/` 등)가 그렇다. 키를 볼 수 없으므로 관리자 포트에서는 키 유무와 상관없이 컨테이너의 응답이다(예: `TRACE` 405, `;` 경로 400, 본문은 계약 아님). 공개 포트에서는 관리자 경로가 아닌 같은 요청과 같은 응답이라 관리자 API가 있다는 것을 더 알리지 않는다. 두 포트 모두 키 조회와 접속기록이 없다. 관리자 커넥터에서 `TRACE`를 켜지 않는다. 켜면 요청 헤더가 응답 본문에 되돌아와 키가 실릴 수 있다.

### 1.5 접속기록

- 관리자 엔드포인트를 처리하기 전에 요청마다 접속기록 한 행을 DB에 커밋한다. 기록하지 못하면 엔드포인트를 처리하지 않고 `500 INTERNAL_SERVER_ERROR`다. DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못해 기록하지 못하면 `503 SERVER_BUSY`와 `Retry-After: 1`이다(00 §8).
- 남기는 것: 운영자, 키 ID, 요청 ID(§1.6), 시각, 수행 업무(메서드와 경로 패턴, `HEAD` 포함, 예: `GET /api/admin/v1/artists/{artistId}`), 대상 아티스트(경로의 `artistId`가 §2의 형식에 맞을 때).
- 인증에 실패한 요청(401)과 공개 포트의 404는 남기지 않는다. 형식이 틀린 `artistId`(400)는 대상 없이 남긴다.
- 접속지(IP)는 SSH 접속 기록이 맡는다. 앱이 보는 주소는 터널 끝(`127.0.0.1`)이다. 요청과 SSH 세션은 운영자 계정과 시각으로 잇는다. 운영자는 동시에 터널을 하나만 열고, 겹친 시간의 요청은 월 점검에서 후보 IP와 확인 결과로 남긴다(runbook "접속기록 점검").
- 접속기록을 조회하는 API는 없다. 점검은 runbook SQL로 한다.
- 관리자 `GET`은 데이터를 바꾸지 않으므로 그대로 다시 보내도 된다. 다시 보낸 요청도 접속기록을 한 행 남긴다.

### 1.6 요청 ID

00 §11과 같다. 응답의 `X-Request-Id` 값이 접속기록의 요청 ID, 서버 로그의 `requestId`와 같다. 운영자는 이 값으로 자기 요청의 기록을 찾는다.

### 1.7 공개 문서

- 관리자 경로는 공개 `/v3/api-docs`와 Scalar에 싣지 않는다. 이 문서가 계약이다. 00 §10(Scalar 태그, 컨트롤러 문서 어노테이션, 프론트 공지)은 관리자 API에 적용하지 않는다.

### 1.8 요청 한도

- 관리자 `GET`에는 요청 한도가 없다. 관리자 쓰기의 한도는 첫 관리자 쓰기 계약이 정한다.

---

## 2. 엔드포인트

| 메서드 | 경로 | 응답 | 페이지 |
|---|---|---|---|
| `GET` | `/api/admin/v1/artists/{artistId}` | 요약(§3) | 없음. 크기가 정책으로 고정된다(증빙 3개 이하, 플랫폼 2개 이하) |
| `GET` | `/api/admin/v1/artists/{artistId}/evidence-events` | 증빙 확인 이력(§4.1) | 00 §5 |
| `GET` | `/api/admin/v1/artists/{artistId}/external-account-events` | 외부 계정 연결 이력(§4.2) | 00 §5 |

- `artistId`는 정규형 UUID(8-4-4-4-12자리, 대소문자 구분 없음)만 받는다. `1-2-3-4-5` 같은 축약형은 `400 INVALID_ARTIST_ID`다. 공개 조회(01 §1)와 같은 검사다. 응답의 `artistId`는 소문자다(00 §6).
- 대상은 `users` 행이 있고 역할이 `ARTIST`인 계정이다. 계정 상태(`ACTIVE`, `SUSPENDED`, `WITHDRAWN`)와 상관없이 조회한다. 공개 조회와 달리 `SUSPENDED`·`WITHDRAWN`을 404로 숨기지 않는다.
- 한 응답의 값은 한 시점(한 읽기 전용 트랜잭션)에서 읽는다. 이력 페이지의 `items`와 `totalElements`도 같은 시점 값이다.

## 3. 요약 응답

| 필드 | 타입 | 뜻 |
|---|---|---|
| `artistId` | string(UUID) | 조회한 아티스트 |
| `accountStatus` | string | `ACTIVE`, `SUSPENDED`, `WITHDRAWN` 중 하나. 항상 있다 |
| `evidence` | array | 지금 있는 증빙 확인 기록. 없으면 `[]` |
| `evidence[].verificationType` | string | `BUSINESS_REGISTRATION`, `PERFORMANCE_PARTICIPATION`, `OFFICIAL_ACTIVITY` 중 하나 |
| `evidence[].verifiedAt` | string(시각) | 확인한 시각 |
| `externalAccounts` | array | 지금 있는 플랫폼 연결. 없으면 `[]` |
| `externalAccounts[].platform` | string | `YOUTUBE`, `SPOTIFY` 중 하나 |
| `externalAccounts[].connectedAt` | string(시각) | 연결한 시각 |
| `externalAccounts[].lastConfirmedAt` | string(시각) | 서버가 이 연결을 마지막으로 확인한 시각. YouTube는 채널 ID 확인 작업이나 다시 연결한 시각, Spotify는 연결하거나 다시 연결한 시각이다 |

- `evidence`는 Trust Profile이 지금 보여 주는 증빙 항목과 같다. 순서는 위 표의 `verificationType` 순서다.
- `externalAccounts`는 **현재 플랫폼 연결**이다. Trust Profile의 `EXTERNAL_ACCOUNT` Verification과 다르다. 공개 판정에 쓰지 않는 연결(예: Spotify)도 나온다. 순서는 `YOUTUBE`, `SPOTIFY`다.
- 플랫폼 계정 ID, 채널 URL, 표시 이름은 없다.
- 응답 크기가 정해져 있어 필드가 `null`인 경우가 없다.

## 4. 이력 응답

두 이력 모두 00 §5 페이지(`page` 기본 0, `size` 기본 20, 최대 100)다. 순서는 `occurredAt` 내림차순, 같으면 `eventId` 내림차순이다.

### 4.1 증빙 확인 이력

| 필드 | 타입 | 뜻 |
|---|---|---|
| `eventId` | string(UUID) | 감사 기록 ID |
| `evidenceVerificationId` | string(UUID) | 이 사건이 가리키는 증빙 확인 기록 ID. 취소된 기록이면 지금은 없다 |
| `verificationType` | string | §3과 같은 세 값 |
| `eventType` | string | `GRANTED`(기록) 또는 `REVOKED`(취소) |
| `operator` | string | runbook에 적힌 운영자 GitHub 아이디 |
| `reason` | string 또는 `null` | 취소 사유 코드. `EVIDENCE_INVALID`, `FACT_CHANGED`, `ARTIST_REQUEST`, `RECORDED_IN_ERROR` 중 하나 |
| `occurredAt` | string(시각) | 사건 시각 |

- `reason`은 `eventType`이 `GRANTED`이면 `null`이고, `REVOKED`이면 항상 있다.
- `operator`는 "기록된 운영자"다. DB는 이 값을 SQL을 실행한 사람과 묶지 않는다(ADR artist_trust_architecture/10 7번). 실행자 보증으로 읽지 않는다.

### 4.2 외부 계정 연결 이력

| 필드 | 타입 | 뜻 |
|---|---|---|
| `eventId` | string(UUID) | 감사 기록 ID |
| `externalAccountId` | string(UUID) | 이 사건의 연결 ID. 해제된 연결이면 지금은 없다 |
| `platform` | string | `YOUTUBE` 또는 `SPOTIFY` |
| `eventType` | string | `CONNECTED` 또는 `DISCONNECTED` |
| `actor` | string | `ARTIST`(본인), `SYSTEM`(확인 작업), `OPERATOR`(운영자) |
| `reason` | string 또는 `null` | `SYSTEM`이면 `CHANNEL_NOT_PUBLIC` 또는 `UNVERIFIED_30_DAYS`, `OPERATOR`이면 `TAKEDOWN_RIGHTS` 또는 `TAKEDOWN_IMPERSONATION` |
| `occurredAt` | string(시각) | 사건 시각 |

- `reason`은 `actor`가 `ARTIST`이면 `null`이고, 그 밖에는 항상 있다.
- 운영자 아이디 필드가 없다. 외부 계정 감사 기록은 운영자 신원을 저장하지 않는다. 값을 지어내지 않는다.

### 4.3 이력이 비어 있는 경우

- 이력이 없으면 `items: []`, `totalElements: 0`이다.
- `WITHDRAWN` 계정은 탈퇴 처리(NSU-167)가 감사 기록을 지운 뒤라면 이력이 비어 있을 수 있다. 오류가 아니다.
- 마지막 페이지를 넘긴 `page`는 `200`, `items: []`다(00 §5).

## 5. 응답 상태와 오류

새 `code`는 없다. 검사 순서는 §1.4다.

| 상황 | HTTP | `code` |
|---|---|---|
| 공개 포트로 온 요청 | 404 | 없음(본문 없음) |
| 관리자 키가 없거나 인증되지 않음(§1.3) | 401 | `AUTHENTICATION_REQUIRED` |
| 접속기록 저장 실패 | 500 | `INTERNAL_SERVER_ERROR` |
| 키 조회·접속기록 저장·조회에서 DB 연결을 연결 대기 상한(약 1초) 안에 빌리지 못함. `Retry-After: 1`(00 §8) | 503 | `SERVER_BUSY` |
| `artistId`가 정규형 UUID가 아님(§2) | 400 | `INVALID_ARTIST_ID` |
| `page`·`size`가 숫자가 아니거나 범위 밖(00 §5) | 400 | `VALIDATION_ERROR` |
| 계정이 없거나 역할이 `ARTIST`가 아님 | 404 | `ARTIST_NOT_FOUND` |
| 사용자 인증이 관리자 핸들러에 닿음(백스톱, §1.4) | 403 | `ACCESS_DENIED` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |
| 관리자 키로 부른 없는 관리자 경로, 지원하지 않는 메서드(§1.4) | 404, 405 | 계약 아님(Spring MVC 표준 응답) |

- `SUSPENDED`·`WITHDRAWN` 아티스트는 404가 아니다.
- 요약 엔드포인트는 `page`·`size`를 읽지 않는다. 보내도 무시한다.

## 6. 테스트 기준

DB가 관여하는 경우(접속기록, 키 상태, 정렬, 페이지, 스냅샷)는 실제 PostgreSQL(Testcontainers)로 확인한다. 포트 기준은 MockMvc(`localPort`를 관리자 포트로 바꿈)와 실제 서버(`RANDOM_PORT`) 둘 다로 확인한다.

| 대상 | 경우 |
|---|---|
| 공개 포트 | 세 경로 모두 키 없이, 유효한 관리자 키로, 사용자 JWT로 부르면 404이고 본문이 없다. 접속기록 행이 생기지 않는다. `X-Forwarded-Port`·`X-Forwarded-Host`·`Forwarded`(`by="_x:<관리자 포트>"` 포함) 헤더를 관리자 포트로 꾸며도 404다. 관리자 포트를 설정하지 않은 앱에서도 404다. 컨테이너·firewall이 거절하는 요청(`TRACE`, `;` 경로)은 관리자 경로가 아닌 같은 요청과 상태·본문이 같고 접속기록이 없다 |
| 관리자 포트의 다른 경로 | `/api/v1/artists/{id}/trust-profile`, `/actuator/health`, `/v3/api-docs`, `/.well-known/oauth-protected-resource`는 키 없이 401, 유효한 관리자 키로 403이다 |
| 인증 | 헤더 없음, `Basic`, 빈 `Bearer`, `nsuadm_`이 없는 값, 길이가 틀린 값, 모르는 키, 만료된 키(`Clock`을 옮김), 폐기 UPDATE 바로 다음 요청, 비활성 운영자의 키, ARTIST·EVENT_PARTNER JWT는 모두 `401 AUTHENTICATION_REQUIRED`다. `?access_token=`과 폼 본문의 키도 401이다. 관리자 키로 부른 사용자 API(`/api/v1/me/events` 등)는 401이다. 풀의 연결을 모두 빌린 채 형식이 맞는 아는 키와 모르는 키로 부르면 둘 다 `503 SERVER_BUSY`와 `Retry-After: 1`이고 본문이 같다(형식 밖 값은 DB를 보지 않아 `401`). 어느 응답에도 `Set-Cookie`가 없다 |
| 접속기록 | 200 응답 하나에 행 하나가 생기고 운영자, 키 ID, 요청 ID, 경로 패턴, 대상, 시각이 맞다. 응답의 `X-Request-Id`가 행의 요청 ID와 같다. 형식이 틀린 `artistId`(400)는 대상이 `null`인 행, 없는 아티스트(404)는 대상이 있는 행을 남긴다. 401은 행을 남기지 않는다. 저장이 실패하면 500이고 조회가 일어나지 않는다. 저장할 때 연결 대기 상한을 넘기면 503 `SERVER_BUSY`이고 조회가 일어나지 않는다 |
| 검사 순서 | 형식이 틀린 `artistId`는 키가 없으면 401, 있으면 `INVALID_ARTIST_ID`다. 형식이 틀린 `artistId`와 `size=0`을 함께 보내면 `INVALID_ARTIST_ID`다. `size=abc`는 `ProblemDetail`이 아니라 `VALIDATION_ERROR`다. `page=-1`, `size=0`, `size=101`은 `VALIDATION_ERROR`, `size=100`은 통과다. 없는 ID와 EVENT_PARTNER의 ID는 `ARTIST_NOT_FOUND`다. 축약형 `1-2-3-4-5`는 `INVALID_ARTIST_ID`이고 접속기록의 대상이 `null`이다 |
| 없는 경로·메서드 | 관리자 키로 부른 `/api/admin/v1/unknown`은 404, `POST /api/admin/v1/artists/{artistId}`는 405이고 둘 다 접속기록이 없다. 키 없이 부르면 401이다 관리자 키로 보낸 `HEAD /api/admin/v1/artists/{artistId}`는 `GET`과 같은 상태이고 `HEAD` 접속기록 한 행을 남긴다. `OPTIONS`는 `200`이고 기록이 없다. GET·HEAD·POST·PUT·PATCH·DELETE·OPTIONS·TRACE 어느 메서드도 `500`이 아니다 |
| 시작 검사 | 관리자 포트가 공개 포트와 같거나 1~65535 밖이면 컨텍스트가 시작하지 않는다. 관리자 주소를 해석할 수 없으면(뒤 공백, 따옴표, 없는 호스트 이름) 컨텍스트가 시작하지 않는다 |
| 계정 상태 | `ACTIVE`, `SUSPENDED`, `WITHDRAWN` 아티스트가 모두 200이고 `accountStatus`가 그 값이다 |
| 요약 | 필드 이름과 모양이 §3과 정확히 같다. 증빙을 `OFFICIAL_ACTIVITY`, `BUSINESS_REGISTRATION` 순서로 넣어도 응답은 §3 순서다. 연결이 YouTube·Spotify 둘이면 그 순서다. 없으면 `[]`다. `lastConfirmedAt`이 마지막 확인 시각이다. 시각은 `+09:00` 초 단위다. 대문자로 보낸 `artistId`가 소문자로 나온다 |
| 이력 | `occurredAt` 내림차순이고, 같은 시각이면 `eventId` 내림차순이다. 다른 아티스트의 사건이 나오지 않는다. 25건을 `size=20`으로 읽으면 0쪽 20건·1쪽 5건, `totalElements` 25, `totalPages` 2다. 2쪽은 200, `[]`다. `GRANTED`·`ARTIST` 사건의 `reason`은 `null`이다. 외부 계정 사건에 `operator` 필드가 없다 |
| 한 시점 | 이력의 행 조회와 개수 조회 사이에 다른 트랜잭션이 사건을 넣고 커밋해도 `items`와 `totalElements`가 맞는다 |
| 개인정보 | 픽스처에 이메일, 전화번호, 실명 본인확인 기록, YouTube 채널 ID를 넣어도 세 응답 본문 어디에도 그 값이 없다 |
| 공개 문서 | `/v3/api-docs`에 `/api/admin`으로 시작하는 경로와 `Admin`으로 시작하는 스키마가 없다 |
| 로그 | 요청을 처리한 로그에 키 값과 운영자 아이디가 없다 |

## 7. 예시

터널을 연 노트북에서 부른다(runbook). 아래 `18081`은 터널의 노트북 쪽 포트다.

```bash
ITEM='<내 GitHub 아이디>/<키 ID>'   # 키체인 항목 이름(runbook "키체인에 저장")
admin_get() {   # 키를 명령행 인자로 넘기지 않고 표준 입력으로 curl에 준다. 터널이 아니거나 키체인에서 못 읽으면 부르지 않는다
  local k
  # 노트북 18081에서 listen하는 프로그램이 ssh 하나일 때만 키를 보낸다. 다른 프로그램이면 키가 그쪽으로 간다
  [ "$(lsof -nP -iTCP@127.0.0.1:18081 -sTCP:LISTEN -Fc | sed -n 's/^c//p' | sort -u)" = ssh ] || { echo "127.0.0.1:18081이 ssh 터널이 아니다. 키를 보내지 않는다" >&2; return 1; }
  k=$(security find-generic-password -s nsu-admin-key -a "$ITEM" -w) || { echo "키체인 항목이 없다: $ITEM" >&2; return 1; }
  printf 'Authorization: Bearer %s\n' "$k" | curl -s -H @- "$1"
}
admin_get http://127.0.0.1:18081/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60
```

```json
{
  "artistId": "0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60",
  "accountStatus": "SUSPENDED",
  "evidence": [
    { "verificationType": "OFFICIAL_ACTIVITY", "verifiedAt": "2026-11-25T14:03:00+09:00" }
  ],
  "externalAccounts": [
    { "platform": "YOUTUBE", "connectedAt": "2026-11-20T10:00:00+09:00", "lastConfirmedAt": "2026-11-27T03:00:00+09:00" }
  ]
}
```

```bash
admin_get "http://127.0.0.1:18081/api/admin/v1/artists/0192f3a4-7b1c-7a00-9e2f-3b5c1d2e4f60/evidence-events?page=0&size=20"
```

```json
{
  "items": [
    {
      "eventId": "0193a1b2-0000-7000-8000-000000000002",
      "evidenceVerificationId": "0193a1b2-0000-7000-8000-0000000000a1",
      "verificationType": "OFFICIAL_ACTIVITY",
      "eventType": "REVOKED",
      "operator": "octocat",
      "reason": "FACT_CHANGED",
      "occurredAt": "2026-11-28T09:10:00+09:00"
    },
    {
      "eventId": "0193a1b2-0000-7000-8000-000000000001",
      "evidenceVerificationId": "0193a1b2-0000-7000-8000-0000000000a1",
      "verificationType": "OFFICIAL_ACTIVITY",
      "eventType": "GRANTED",
      "operator": "octocat",
      "reason": null,
      "occurredAt": "2026-11-25T14:03:00+09:00"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 2,
  "totalPages": 1
}
```

```json
// GET /api/admin/v1/artists/{artistId}/external-account-events
{
  "items": [
    {
      "eventId": "0193a1b2-0000-7000-8000-000000000010",
      "externalAccountId": "0193a1b2-0000-7000-8000-0000000000b1",
      "platform": "YOUTUBE",
      "eventType": "DISCONNECTED",
      "actor": "OPERATOR",
      "reason": "TAKEDOWN_RIGHTS",
      "occurredAt": "2026-11-29T11:00:00+09:00"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

```json
// 키 없이 관리자 포트로 부름: 401
{ "code": "AUTHENTICATION_REQUIRED", "message": "..." }
```

공개 포트로 부르면 상태 404, 본문 없음이다. 위 예시의 `message` 문구는 `ErrorCode`의 기존 문구를 그대로 쓴다.

## 8. 함께 바뀌는 문서

- [00_conventions.md](./00_conventions.md) §1: 관리자 API 줄에 이 문서와 ADR 링크를 달고, §7·§8·§10과 다른 점은 이 문서를 따른다고 적었다.
- [00_conventions.md](./00_conventions.md) §7: "관리자 API(`/api/admin/v1`)의 인증과 호출 주체는 이 절이 아니라 12 §1을 따른다" 한 줄을 더했다.
- [runbook 관리자 키와 접속기록](../runbook/admin_operator_keys.md)을 새로 썼다.
- ADR [authentication/00](../adr/authentication/00_csrf_protection_for_bearer_api.md) Decision 6: 공개 포트 차단 체인을 다시 본 결과(CSRF 보호를 다시 켜지 않는다)를 한 줄 더했다.
- [01 Trust Profile](./01_trust_profile.md)은 바꾸지 않는다. 공개 응답에 관리자 값이 들어가지 않는다.
