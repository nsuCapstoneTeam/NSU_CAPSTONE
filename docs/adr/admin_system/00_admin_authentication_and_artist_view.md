# ADR: 관리자 인증과 아티스트 조회 — 첫 관리자 API와 그 기반

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-02** (NSU-80 설계 세션, 김동엽). 범위(질문 01)와 운영자 접속 조치·키 저장 위치(질문 02), 동시 SSH 터널의 접속지(질문 03)는 2026-12-02 사용자가 권장안으로 정했다("사람이 정한 것"). 나머지는 근거 문서와 architect 결과(Codex 교차 심판)로 설계 세션이 정했다
- 요구사항: SSOT(최종 승인 v1.17.1)의 `ADMIN-094`(서비스 운영자는 별도 Admin 시스템을 가진다), `AUDIT-099`(감사 로그), `SEC-120`(개인정보 최소화), `ARCH-113`·`ARCH-115`(2-Server, MSA 금지). Linear NSU-80, GitHub #94
- 법: 「개인정보의 안전성 확보조치 기준」(개인정보보호위원회고시 제2026-9호, 2026-07-01 시행) 제5조·제6조·제7조·제8조. 2026-12-02 국가법령정보센터 본문으로 확인했다
- 관련: [12 관리자 아티스트 조회 계약](../../api/12_admin_artist_view.md), [00 API 공통 규칙](../../api/00_conventions.md) §1·§5·§8, [runbook 관리자 키와 접속기록](../../runbook/admin_operator_keys.md), [artist_trust_architecture/10](../artist_trust_architecture/10_evidence_verification_records.md) 7·9번, [07 D45](../artist_trust_architecture/07_external_account_verification_policy.md), [external_links/00](../external_links/00_external_account_links.md) 2·3·7번, [authentication/00](../authentication/00_csrf_protection_for_bearer_api.md) 6번, [logging/00](../logging/00_structured_logs_and_request_id.md) Decision 7·9, [identity_verification/01](../identity_verification/01_identity_verification_attempt_and_record.md), NSU-104, NSU-129, NSU-133, NSU-145, NSU-155, NSU-167, NSU-185, NSU-193, NSU-202, NSU-203

---

## Decision

운영자가 아티스트 한 명의 계정 상태, 증빙 확인 기록과 그 이력, 외부 계정 연결과 그 이력을 조회하는 관리자 API를 만든다. 이 API는 첫 관리자 API다. 그래서 뒤의 관리자 기능(NSU-104 신고 처리, NSU-193 댓글 삭제, NSU-145 증빙 접수, `ADMIN-095` v1.19 AudD 판정)이 다시 쓸 기반도 함께 만든다. 기반은 운영자 키, 관리자 포트와 보안 체인, `@AdminApi`, `AdminOperator`, 접속기록이다. 이 이슈의 엔드포인트는 모두 읽기 전용(`GET`)이다.

| # | 정한 것 | 결정 | 정한 사람 |
|---|---|---|---|
| 1 | 범위 | 계정 상태, 증빙 확인 기록과 이력, 외부 계정 연결과 이력. 공연 결과 항목, `REPUTATION_MANIPULATION_SUSPECTED`, 관리자 쓰기, 관리자 화면은 넣지 않는다 | 사용자(질문 01 A·가) |
| 2 | "별도 Admin 시스템"의 뜻 | 같은 Spring 앱 안에 관리자 전용 포트·경로·인증을 따로 둔다. 별도 서버를 두지 않고 SSOT를 고치지 않는다 | 설계 세션(근거 문서) |
| 3 | 경로 | `/api/admin/v1/**`. 사용자 API(`/api/v1`)와 버전을 따로 올린다 | 설계 세션(architect 수렴) |
| 4 | 네트워크 경계 | 관리자 API는 앱의 별도 포트(관리자 포트)로만 받는다. 관리자 포트는 서버 루프백에만 열고 nginx가 넘기지 않는다. 운영자는 SSH 터널로 부른다. 공개 포트로 온 `/api/admin/**`는 키를 읽지 않고 404다. 관리자 포트를 설정하지 않으면 관리자 API가 닫힌다 | 사용자(질문 02-1 가) |
| 5 | 자격 증명 | 운영자마다 opaque 키 `nsuadm_` + 43자. 서버는 SHA-256만 저장한다. 수명은 최대 90일(runbook 기본 30일). 폐기는 다음 요청부터 걸린다 | 형식·수명은 설계 세션. 저장 위치(DB 표)는 사용자(질문 02-2 가) |
| 6 | 인증 방식 | `Authorization: Bearer` 헤더만 받는다. CSRF·폼 로그인·Basic·쿼리 토큰이 없고 세션을 만들지 않는다(STATELESS). 사용자 JWT는 관리자 포트에서, 관리자 키는 인증이 필요한 사용자 API에서 401이다 | 설계 세션(authentication/00 6번 재검토, 유지) |
| 7 | 권한 | 권한은 `OPERATOR` 하나다. 관리자 체인의 URL 규칙이 막고, `@AdminApi`의 `@PreAuthorize`가 백스톱이다 | 설계 세션(architect 수렴) |
| 8 | 접속기록 | 관리자 핸들러를 실행하기 전에 접속기록(운영자, 키 ID, 요청 ID, 시각, 수행 업무, 대상 아티스트)을 DB에 커밋한다. 기록하지 못하면 조회하지 않고 500이다. 앱에는 기록을 고치거나 지우는 코드가 없다 | 사용자(질문 02-1 가) |
| 9 | 응답 모양 | 요약 1개(고정 크기)와 감사 표마다 이력 1개(00 §5 페이지). 한 응답은 한 스냅샷에서 읽는다 | 설계 세션(Codex 심판, 계약 4:2) |
| 10 | 모듈 경계 | 감사 표는 admin이 가진 포트를 각 모듈 안의 클래스가 구현해 읽는다. admin 코드는 모듈의 패키지·표 이름을 쓰지 않는다 | 설계 세션(10 9번, external_links/00 3번 유지) |
| 11 | 공개 문서 | 관리자 경로는 공개 `/v3/api-docs`·Scalar에서 뺀다. 계약은 [12](../../api/12_admin_artist_view.md)가 맡는다 | 설계 세션 |
| 12 | 공유 파일 | `SecurityConfig`·`JwtConfig`·`UserRole`·`ErrorCode`·`OpenApiDocsIntegrationTest`·`UserRequestLimitCoverageIntegrationTest`·두 스캔 테스트·`PublicSurfaceTest`를 고치지 않는다. 새 에러 코드가 없다 | 설계 세션 |
| 13 | 운영자 신원 | GitHub 아이디(`^[A-Za-z0-9-]{1,39}$`). 증빙 감사 `operator`와 같은 형식이라 뒤의 관리자 쓰기가 감사 행에 그대로 쓴다 | 설계 세션(10 7번과 같은 형식) |

---

## 리뷰 이력과 정해진 것

### 사람이 정한 것 (다시 묻지 않는다)

2026-12-02 22:35 사용자가 네 항목 모두 권장안으로 정했다("나머지는 전부 권장안으로 진행해", 지휘 세션 전달). 질문은 지휘 세션 작업 폴더의 `q-01-scope.md`와 `q-02-admin-auth.md`다. 고르지 않은 답은 "버린 선택지"에 있다.

| 질문 | 정한 답 | Decision |
|---|---|---|
| 01-1 보여 줄 항목 | A: 계정 상태 + 증빙·외부 계정 이력 | 1번 |
| 01-2 `REPUTATION_MANIPULATION_SUSPECTED` | 가: 생성 조건은 후속 이슈(NSU-202) | 1번 |
| 02-1 운영자 접속 조치 | 가: 관리자 포트 + 접속기록 표 | 4·8번 |
| 02-2 키 저장 위치 | 가: DB 표 + runbook SQL | 5번 |
| 03 동시 SSH 터널의 접속지 | 가: 규칙 "운영자당 동시 터널 하나" + 월 점검에서 겹친 세션 탐지, 겹친 시간의 요청은 후보 IP와 확인 결과로 기록 | 8번 |

- 질문 03은 2026-12-02 23시대에 사용자가 정했다("(가)로 진행해", 지휘 세션 작업 폴더 `q-03-ssh-attribution.md`). Codex 설계 리뷰의 구조 지적(같은 운영자가 다른 IP에서 터널 두 개를 열면 조회의 접속지를 하나로 정할 수 없다)에서 나왔다. 버린 답: (나) 운영자별 출발 IP 하나만 허용(IP가 바뀔 때마다 서버 설정을 고쳐야 한다), (다) 앱이 원격 포트를 남기고 서버 감사로 SSH 연결에 잇는 방식(서버 감사 설정·보관·대조 절차의 운영 부담). (가)는 겹침을 막지 못하지만 월 점검에서 빠짐없이 찾는다.
- 마이그레이션은 1개다. 번호는 지휘 세션이 정했다(V18, 임시. 머지 직전에 main 최대 + 1로 맞춘다).
- 배포 요구사항(관리자 포트를 서버 밖에 열지 않음, SSH 접속 기록 보관)이 생긴다. NSU-129에 넘긴다.

### 근거 문서로 정한 것

- 2번: "별도 Admin 시스템"을 같은 앱 안의 별도 포트·경로·인증으로 읽는다(Rationale 2번). 근거 문서가 정하므로 묻지 않았다. 사용자가 질문 02-1에서 같은 서버 안의 별도 포트를 골라 같은 방향을 정했다.
- authentication/00 Decision 6 재검토: 공개 포트 차단 체인은 인증 전에 경로만 보고 404로 응답해 6번의 두 번째 조건에 닿는다. 이 체인은 상태를 바꾸지 않고 쿠키·세션을 쓰지 않는다. 관리자 체인은 Bearer 헤더만 받는다. 그래서 CSRF 보호를 다시 켜지 않는다. authentication/00 6번에 NSU-174와 같은 방식으로 한 줄을 더했다.
- `ADMIN-095` 등 운영자 판정·쓰기는 각 이슈가 관리자 API로 옮기기 전까지 runbook으로 한다. 이 ADR은 조회와 인증 기반만 만든다.
- 응답에서 빼는 개인정보(실명 본인확인 정보, 증빙 원본, 플랫폼 계정 ID·URL)는 `SEC-120`, 10 7번, external_links/00 7번이 이미 정했다.

### 회차별로 바꾼 것

- 설계 리뷰 전이다.
- 설계 리뷰 전 계약 검토(`api-and-interface-design`, 2026-12-02): 이력 필드 `recordId`를 `evidenceVerificationId`로 바꿨다(외부 계정 이력의 `externalAccountId`와 같은 이름 규칙). `artistId` 정규형 검사, enum 값이 늘어나는 규칙, 없는 경로·메서드, 재시도와 접속기록, 포트 시작 검사를 계약에 적었다.
- 문서 정합성 검사(Sonnet 4축, 2026-12-02) 지적 35건(High 1, Medium 9, Low 25)을 반영했다. 큰 것은 다섯이다. 관리자 포트 매처가 권한 평가용 가짜 요청에서 예외를 내 `UserRequestLimitCoverageIntegrationTest`를 깨는 문제는 전용 매처로 막았다. 접속기록 보관·시연 초기화는 NSU-185가 아니라 NSU-203에 넘겼다. NSU-167·NSU-129에 넘길 일을 더했다. 00 §1에 관리자 예외 안내를 달았다. 증빙 종류를 거울 enum으로 두고 접속기록용 `TransactionTemplate`을 REQUIRES_NEW 전용 인스턴스로 바꿨다.
- Codex 설계 리뷰 1회차 지적 7건(구조 1건은 질문 03), 2회차 지적 2건을 반영했다. 2회차의 "폐기 확인 오판"은 1회차 "빈 404 성공 오판"과 같은 종류(빈 입력에도 나오는 응답을 성공 신호로 읽음)라, 사례 하나를 막지 않고 runbook에 판정 규칙을 일반화했다: 앞 단계가 실패하면(키체인 항목 없음, `UPDATE 0`) 뒤 응답으로 판정하지 않고, 기대한 신호가 모두 있을 때만 성공이다. 호출 함수 `admin_get`도 키체인에서 못 읽으면 부르지 않는다.

### 범위 밖

- 관리자 쓰기(신고 처리 NSU-104, 댓글 삭제 NSU-193, 증빙 접수 NSU-145, AudD 판정 `ADMIN-095` v1.19)와 관리자 화면
- 공연 결과 추적 항목과 `REPUTATION_MANIPULATION_SUSPECTED` 생성 조건(NSU-202, 질문 01-2)
- 운영자가 runbook으로 하는 DB 직접 접속의 접속기록(NSU-203)
- 접속기록·키 행의 보관 기간과 파기(NSU-203), 서버 접속·포트 공개 설정(NSU-129), 개인정보처리방침의 접속기록 문구(NSU-133)

---

## Context

- 관리자 신원이 없다. `UserRole`과 `ck_users_role`은 `ARTIST`·`EVENT_PARTNER` 둘뿐이다. `ADMIN-094`는 운영자를 세 번째 사용자 역할이 아니라 별도 시스템으로 둔다.
- 운영자는 DB에 직접 접속해 runbook SQL로 증빙 확인 기록([evidence_verification](../../runbook/evidence_verification.md))과 외부 계정 takedown([external_account_takedown](../../runbook/external_account_takedown.md))을 한다. 취소 이력과 해제 이력도 SQL로 본다.
- 07 D45와 10은 증빙·외부 계정 취소의 사실과 사유를 공개하지 않고 관리자 API(NSU-80)에서만 다룬다고 정했다. 01 §5도 관리자 조회를 별도 Admin API로 넘겼다.
- 보안 체인은 `securityFilterChain` 하나다. 로그인한 사용자는 아직 핸들러가 없는 `/api/admin/**` 경로에서도 인증을 통과한다.
- 두 감사 표는 스캔 테스트가 지킨다. 모듈 밖 운영 코드는 그 모듈의 패키지·표 이름을 쓸 수 없다(10 9번, external_links/00 3번).
- 공개 조회의 `ArtistReadAccess.require`는 행사 파트너가 부를 때 `SUSPENDED`·`WITHDRAWN` 계정을 404로 숨긴다. 운영자는 그 상태를 봐야 한다.
- architect 뒤에 「개인정보의 안전성 확보조치 기준」 본문을 확인했다(Rationale "법 조문 대조"). 운영자가 아티스트 정보를 보는 일에 접속 제한(제6조)과 접속기록(제8조)이 걸린다. 그래서 질문 02를 법 조문 기준으로 다시 물었다.
- 이 API의 인증 기반은 뒤의 관리자 쓰기 기능이 그대로 쓴다. 그래서 운영자 신원은 나중에 감사 행의 행위자가 될 수 있어야 한다.

---
## Rationale

### 2. "별도 Admin 시스템"의 뜻 (근거 문서로 정함)

- `ARCH-113`·`ARCH-115`는 Spring Boot 메인 서버와 Python AI 서버의 2-Server 구조를 정하고 MSA를 금지한다. 관리자용 서버를 따로 두면 이 구조와 어긋난다.
- 00 §1은 "관리자 기능은 일반 사용자 API와 분리한다. 관리자 API의 경로와 인증은 별도 계약으로 정한다"고 적었다(2026-10-12 강석윤 님 확인). 01 §5도 관리자 조회를 별도 Admin API(NSU-80)로 넘겼다.
- 그래서 "별도 시스템"을 같은 앱 안의 별도 포트·경로·인증·권한 공간으로 읽는다. 사용자 역할(`UserRole`)을 늘리지 않는다. SSOT는 이 해석과 어긋나지 않으므로 고치지 않는다.

### 3·6·7. 경로, 인증, 권한

- 경로를 `/api/admin/v1`로 둔다. 사용자 API 접두사 안(`/api/v1/admin`)에 두면 사용자 체인의 `/api/v1/**` 규칙이 나중에 관리자 경로까지 덮을 수 있고, 버전도 사용자 API와 묶인다.
- 관리자 체인은 별도 `@Configuration`에 둔다. 빈 이름이 `securityFilterChain`이 아니고 `@Primary`가 아니다. 그래서 필드 이름으로 사용자 체인을 주입받는 기존 테스트(`LoginFlowIntegrationTest` 등)와 `@WebMvcTest` 슬라이스가 그대로 돈다.
- 키는 Spring Security의 opaque token 인증(`BearerTokenAuthenticationFilter`와 `OpaqueTokenAuthenticationProvider`)에 직접 만든 introspector 하나를 붙여 읽는다. 관리자 체인은 `oauth2ResourceServer()` DSL을 쓰지 않고 이 필터를 직접 등록한다. DSL은 `OAuth2ProtectedResourceMetadataFilter`를 인가 검사 앞에 항상 더해 `GET /.well-known/oauth-protected-resource`가 키 없이 응답하고, 이 필터를 끄는 설정이 없다(Spring Security 7.1.1). introspector는 빈으로 등록하지 않고 체인 설정 안에서 만든다. 그래서 다른 체인이 주입받을 `OpaqueTokenIntrospector`·`JwtDecoder` 빈이 늘지 않는다.
- 사용자 JWT는 `nsuadm_` 접두사가 없어 DB를 보지 않고 401이다. 관리자 키는 사용자 체인의 `JwtDecoder`가 읽지 못해 401이다. 관리자 영역은 사용자 토큰을 인증하지 않으므로 403이 아니라 401이 맞다.
- Bearer 헤더만 받으므로 브라우저가 자동으로 보내는 자격 증명이 없다. authentication/00 6번(CSRF를 켜지 않는 근거)이 그대로 성립한다.
- `@AdminApi`는 `@RestController`와 `@PreAuthorize("hasAuthority('OPERATOR')")`를 합친 메타 어노테이션이다. 관리자 체인이 빠지거나 순서가 틀려 사용자 체인이 관리자 경로를 받아도, 사용자 JWT는 서비스 호출 전에 403으로 끝난다. 권한 문자열은 `AdminAuthority.OPERATOR` 하나에서 나오고, 테스트가 둘이 같은지 확인한다.
- 운영자별 권한 범위는 두지 않는다. 운영자가 백엔드 개발자 두 명뿐이다. 나중에 범위를 나누면 키 표의 열 하나와 introspector의 권한 매핑만 바꾼다. 호출하는 쪽(`@AdminApi`, `hasAuthority`)은 그대로다.

### 4. 네트워크 경계 (사용자 결정, 질문 02-1 가)

고시 제6조 ① 1은 개인정보처리시스템의 접속 권한을 IP 주소 등으로 제한하라고 한다. 키만으로 인터넷 어디서나 받으면, 키가 샜을 때 폐기 전까지 모든 아티스트 정보가 열린다. 그래서 관리자 API를 서버 안쪽 포트로만 받는다.

| 체인 | 순서 | 받는 요청 | 규칙 |
|---|---|---|---|
| 관리자 체인 `adminSecurityFilterChain` | `@Order(1)` | 관리자 포트로 온 요청 전부 | `/api/admin/**`는 `OPERATOR` 권한. 그 밖의 경로는 거절(키가 없으면 401, 있으면 403). 오류 재전송(ERROR 디스패치)은 통과시켜 원래 상태 코드를 지킨다 |
| 공개 포트 차단 체인 `adminPublicPortFilterChain` | `@Order(2)` | 공개 포트로 온 `/api/admin/**` | 모두 본문 없는 404. Bearer 필터가 없어 키를 읽지 않고 DB를 보지 않는다 |
| 사용자 체인 `securityFilterChain` | 마지막(바꾸지 않음) | 나머지 | 지금 그대로 |

- 관리자 포트는 Tomcat 커넥터를 하나 더 붙여 연다. 주소는 `127.0.0.1`이 기본이다. nginx는 공개 포트만 넘긴다(NSU-129 N2 "backend 직접 접근 차단"과 같은 방향). 그래서 관리자 API에 닿으려면 서버에 SSH로 들어와야 한다.
- 체인은 요청이 들어온 소켓의 포트로 고른다. 배포는 `SERVER_FORWARD_HEADERS_STRATEGY=framework`(NSU-129 N2)이고, 이때 `ForwardedHeaderFilter`가 감싼 요청은 `Forwarded: by="_x:<포트>"` 같은 헤더로 `getLocalPort()`까지 바뀐다. 그래서 매처는 요청 래퍼(`ServletRequestWrapper`)를 모두 벗겨 컨테이너가 만든 요청의 `getLocalPort()`를 읽는다. 이 값은 소켓이 받은 포트라 `X-Forwarded-Port`·`Forwarded` 헤더로 바뀌지 않는다. 테스트로 확인한다.
- 경로만으로 체인을 고르면 공개 포트에서도 키를 검사해 401과 200을 나눠 돌려준다. 그러면 인터넷에서 키를 시험해 볼 수 있다. 공개 포트 차단 체인이 이 길을 닫는다.
- 관리자 포트를 설정하지 않으면 커넥터를 만들지 않는다. 관리자 체인은 아무 요청도 받지 않고, 공개 포트의 관리자 경로는 404다. 설정을 빠뜨리면 닫힌 쪽으로 실패한다.
- `server.port`가 음수인 프로세스(HTTP를 끈 시드, ADR identity_verification/01 "Mock 시드")는 서버와 같은 환경(`ADMIN_SERVER_PORT` 포함)을 받아도 관리자 커넥터를 만들지 않고 시작도 거절하지 않는다. 같은 호스트의 서버가 쓰는 관리자 포트와 부딪치지 않게 하기 위해서다.
- 커넥터에는 시작 검사에서 한 번 해석한 IP 주소를 넣는다. 이름을 그대로 넘기면 Tomcat이 다시 해석해 검사한 주소와 다른 곳에 열 수 있다.
- 관리자 포트가 1~65535 밖이거나 공개 포트(`server.port`)와 같으면 앱이 시작하지 않는다. 관리자 주소(`admin.server.address`)를 IP 주소로 해석할 수 없어도(뒤 공백, 따옴표, 없는 호스트 이름) 앱이 시작하지 않는다. Tomcat은 해석에 실패한 주소를 버리고 모든 인터페이스에 열기 때문이다. 해석되는 주소가 루프백이 아니면 시작할 때 WARN 한 줄을 남긴다. 컨테이너 안에서는 `0.0.0.0`이 필요하고, 그때는 컨테이너 포트 게시를 호스트 루프백으로만 한다(NSU-129).
- 운영자는 SSH 로컬 포트 포워딩(`ssh -L`)으로 자기 노트북에서 부른다. 키는 노트북에서 만들고 노트북에만 둔다. 서버 셸과 셸 기록에는 키가 남지 않는다.
- 접속지(IP)는 SSH 접속 기록이 맡는다. 앱이 보는 원격 주소는 터널 끝인 `127.0.0.1`이라 접속지가 되지 못한다. SSH 서버는 터널로 넘긴 연결 하나하나를 기록하지 않으므로, 요청과 SSH 세션은 운영자 계정과 시각으로 잇는다. 그래서 운영자는 동시에 터널을 하나만 연다(질문 03). 월 점검에서 같은 운영자의 SSH 세션이 다른 IP로 겹친 시간을 찾고, 그 시간의 요청은 후보 IP와 운영자 확인 결과를 점검 결과에 남긴다. SSH 계정은 운영자마다 따로 둔다(NSU-129).
- 제5조 ⑥(인증 실패 반복 시 제한)과 제6조 ②(외부 접속의 안전한 인증수단)는 SSH 인증(공개키 인증, 비밀번호 로그인 끔)이 맡는다. 이것은 NSU-129의 배포 요구사항이다. 관리자 키는 256비트 무작위 값이라 대입 공격으로 찾을 수 없다.

### 5. 자격 증명 (저장 위치는 사용자 결정, 질문 02-2 가)

- 운영자마다 키를 따로 준다(제5조 ④). 키는 운영자 노트북에서 `openssl rand 32`로 만든다(256비트). 서버에는 SHA-256 해시만 저장한다(제7조 ①).
- 키가 256비트 무작위 값이라 솔트 없는 해시로도 거꾸로 찾을 수 없다. DB를 읽기만 하는 경로(덤프, 읽기 전용 MCP)가 새도 쓸 수 있는 키가 나오지 않는다.
- 접두사 `nsuadm_`는 사용자 JWT와 섞였을 때 DB를 보지 않고 거절하는 표시다. 비밀 탐지 도구가 키를 알아보게도 한다.
- 수명은 최대 90일이고 DB CHECK가 막는다. runbook 기본값은 30일이다. 교체는 새 키 발급 → 새 키로 조회 확인 → 이전 키 폐기 순서다.
- DB 표(채택, 질문 02-2 가): 운영자 표 `admin_operators`와 키 표 `admin_api_keys`를 둔다. 발급·폐기·비활성화는 runbook SQL로 한다. 행을 지우지 않으므로 발급·폐기 시각이 그대로 권한 부여·말소 내역(제5조 ③, 3년 보관)이 된다. 폐기는 멱등한 UPDATE 한 번이고 다음 요청부터 걸린다. 요청마다 키 해시로 인덱스 조회 한 번이 더해진다.
- 환경변수(버림): 마이그레이션이 없다. 대신 폐기·교체가 재시작 뒤에 걸리고, 값을 바꾸면 이전 내역이 사라진다. 운영자 신원이 배포 설정에 있어 뒤의 감사 열이 FK로 가리킬 수 없다.
- DB에 쓸 수 있는 사람은 운영자 키를 만들 수 있다. 10 7번이 감사 `operator` 열에 이미 받아들인 신뢰 수준과 같다. 로그인·비밀번호 체계를 만들지 않는 대가다.

### 8. 접속기록 (사용자 결정, 질문 02-1 가)

고시 제8조 ①은 개인정보처리시스템에 접속한 자의 접속기록을 1년 이상(고유식별정보·민감정보를 처리하면 2년 이상) 보관하라고 한다. 접속기록은 식별자, 접속일시, 접속지 정보, 처리한 정보주체 정보, 수행업무를 담는다(제2조). 앱 로그는 IP를 남기지 않고(logging/00), 기록 실패를 요청 거절로 묶을 수 없으며, 대상·운영자별 점검(제8조 ②)을 SQL로 할 수 없다. 그래서 앱 로그로는 이 기록을 대신하지 못한다. 접속기록 표 `admin_access_records`에 관리자 요청마다 한 행을 남긴다.

| 고시 항목 | 열 | 값 |
|---|---|---|
| 식별자 | `operator_login`, `api_key_id` | 인증한 운영자와 키 |
| 접속일시 | `occurred_at` | 앱 시계(`Clock`) |
| 접속지 정보 | (SSH 접속 기록) | 앱은 터널 끝 `127.0.0.1`만 본다. 운영자별 SSH 계정과 시각으로 SSH 기록과 잇는다. 운영자는 동시에 터널을 하나만 연다(질문 03). 월 점검에서 같은 운영자의 SSH 세션이 다른 IP로 겹친 시간을 찾고, 그 시간의 요청은 후보 IP와 운영자 확인 결과를 점검 결과에 남긴다 |
| 처리한 정보주체 정보 | `subject_user_id` | 경로의 `artistId`가 정규형 UUID(8-4-4-4-12, `ArtistReadAccess.parseArtistId`와 같은 검사)면 그 값, 아니면 `null` |
| 수행업무 | `route` | 메서드와 경로 패턴(예: `GET /api/admin/v1/artists/{artistId}/evidence-events`) |
| (앱 로그와 잇기) | `request_id` | 서버가 만든 요청 ID(UUID). 들어온 `X-Request-Id`는 읽지 않는다(logging/00) |

- 기록 시점은 핸들러 실행 전이다. MVC `HandlerInterceptor`가 관리자 핸들러(`@AdminApi` 클래스의 메서드)로 가는 요청마다 자기 트랜잭션에서 INSERT하고 커밋한다. 그다음에 조회 트랜잭션이 시작된다.
- 기록하지 못하면 예외가 `GlobalExceptionHandler`로 가 `500 INTERNAL_SERVER_ERROR`이고, 핸들러를 부르지 않는다. 기록 없이 개인정보를 내보내는 길이 없다.
- 인터셉터를 고른 이유: 보안 필터 단계에서는 경로 패턴과 `artistId`를 아직 모른다. 인터셉터는 MVC가 고른 핸들러의 경로 패턴을 알고, 실패를 표준 에러 형식으로 돌려준다.
- 인터셉터는 `@Component`가 아니라 admin 설정 클래스의 `@Bean WebMvcConfigurer` 안에서 등록한다. `@WebMvcTest` 슬라이스는 `HandlerInterceptor`·`WebMvcConfigurer` 타입의 컴포넌트를 스캔하므로, 컴포넌트로 두면 기존 슬라이스 테스트가 접속기록 저장소를 찾지 못해 깨진다. `ExternalAccountConfig`가 같은 방식을 쓴다.
- 인증 실패(401)는 표에 남기지 않는다. 정보주체를 처리하지 않았기 때문이다. 앱 로그에 WARN 한 줄(요청 ID, 키 값 없음)을 남긴다.
- 인증된 주체가 `AdminOperator`가 아니면(백스톱 상황) 기록하지 않고 403 `ACCESS_DENIED`로 끝낸다. 운영자가 확인되지 않은 요청은 핸들러에 닿지 않는다.
- 앱에는 이 표를 고치거나 지우는 코드가 없다(제8조 ③). DB 소유자 권한을 가진 사람의 변경까지 막으려면 DB 역할을 나눠야 한다. 이번에는 하지 않는다(남은 위험).
- 점검(제8조 ②)은 runbook의 "접속기록 점검" 절로 한다. 고시는 점검 주기를 내부 관리계획에 맡긴다. runbook은 월 1회로 적는다.
- 앱은 이 표를 지우지 않는다. 그래서 1년 이상 보관(제8조 ①)이 기본으로 지켜진다. 보관 기간 끝의 파기는 NSU-203이 정한다. 시연 서버 초기화는 최종 평가 다음 날과 2026-12-26 중 늦은 날 DB와 서버 로그를 함께 지운다(SSOT v1.29, identity_verification/00·01). 그때 접속기록과 SSH 접속 기록도 사라진다. 시연 서버가 제8조 보관 대상인지와 함께 NSU-203이 정한다.
- 관리자 요청마다 INSERT 한 번이 더해진다. 관리자 요청은 운영자의 수동 조회라 드물다. 사용자 API에는 영향이 없다.

### 9. 응답 모양

- 요약 `GET /api/admin/v1/artists/{artistId}`: 계정 상태, 현재 증빙 확인 기록(항목, 확인 시각), 현재 플랫폼 연결(플랫폼, 연결 시각, 마지막 확인 시각). 크기가 정책으로 고정돼(증빙 3개 이하, 플랫폼 2개 이하) 페이지가 없다.
- 이력 `.../evidence-events`, `.../external-account-events`: 감사 표마다 하나다. 00 §5 오프셋 페이지(기본 20, 최대 100)이고, `occurredAt` 내림차순 다음 `eventId` 내림차순이다. V10·V12의 `(artist_id, occurred_at)` 인덱스가 아티스트별 시각 순서를 받친다(역방향 스캔). 같은 시각의 `eventId` 순서만 따로 정렬한다.
- 현재 상태는 상태 표에서, 이력은 감사 표에서 읽는다. 이력에서 현재 상태를 계산하지 않는다. 증빙 취소는 상태 행을 지우고, NSU-167·NSU-185가 감사 행을 지우면 계산 값이 어긋나기 때문이다. 운영자의 두 질문("공개 화면에 지금 무엇이 보이나", "왜 그런가")에 각자의 출처로 답한다.
- 데이터 주인 하나에 자원 하나다. 뒤에 정지 이력(NSU-104) 같은 항목이 생기면 포트와 하위 자원을 더한다. 기존 응답 모양은 바꾸지 않는다.
- 한 응답은 한 읽기 전용 트랜잭션(`REPEATABLE READ`)에서 읽는다. 이력 페이지의 `items`와 `totalElements`, 요약의 세 부분이 같은 시점 값이다.
- 계정 상태는 `UserRepository.findAllByIdIn`이 주는 `UserAccountRow(id, role, status)`로 읽는다. `ArtistReadAccess.require`는 쓰지 않는다. 없는 계정과 `ARTIST`가 아닌 계정만 404 `ARTIST_NOT_FOUND`이고, `SUSPENDED`·`WITHDRAWN`은 그대로 보여 준다.
- 현재 플랫폼 연결은 공개 Trust Profile의 `EXTERNAL_ACCOUNT` Verification과 다르다(Spotify 연결도 나온다). 계약 이름을 "현재 플랫폼 연결"로 하고 이 차이를 적는다.
- 증빙 현재 기록은 거울 enum `EvidenceVerificationType` 선언 순서(`BUSINESS_REGISTRATION`, `PERFORMANCE_PARTICIPATION`, `OFFICIAL_ACTIVITY`)로 앱에서 정렬한다. SQL 정렬에 기대지 않는다.
- 외부 계정 감사 표에는 운영자 신원 열이 없다. 응답에 운영자 값을 지어내지 않는다. 열을 더하는 일은 takedown을 관리자 API로 옮기는 이슈(NSU-104)가 정한다.

### 10. 모듈 경계

- admin이 포트 두 개(`EvidenceLedgerSource`, `ExternalAccountLedgerSource`)를 갖고, 각 모듈 안의 클래스가 구현한다. 공개 Trust Profile이 쓰는 `VerificationSource`와 같은 방향이다. 표 이름은 표 주인 모듈만 쓴다.
- admin 패키지의 코드·주석·SQL에는 모듈 패키지·표 이름을 쓰지 않는다. 그래서 두 스캔 테스트(`EvidenceVerificationDisplayOnlyScanTest`, `ExternalAccountDisplayOnlyScanTest`)를 고치지 않는다.
- admin 쪽 enum(증빙 종류, 사건 종류, 취소 사유, 플랫폼, 행위자, 해제 사유)은 모듈 enum을 옮긴 거울이다. 증빙 종류는 trust의 `VerificationType`(값 6개)을 쓰지 않고 증빙 3개 값만 가진 거울을 둔다. 어긋나면 빌드가 실패한다. 외부 계정은 `default` 없는 `switch`로 컴파일이 실패하고, 증빙은 DB CHECK 제약 대조 테스트가 실패한다.
- 공개 DTO·enum에는 아무것도 더하지 않는다(01 §5). admin 밖 핸들러는 admin 타입을 받거나 돌려주지 않는다(격리 테스트).

### 11. 공개 문서에서 빼기

- `springdoc.paths-to-exclude=/api/admin/**`를 admin 설정 파일(`config/admin.properties`, `@PropertySource`)에 둔다. 보안 경로와 문서 노출 기준이 같은 경로 패턴이 된다. 공유 설정 파일과 `OpenApiDocsIntegrationTest`의 개수 검사는 바꾸지 않는다.
- 공개 `/v3/api-docs`는 익명에게 열려 있다. 관리자 스키마를 넣으면 인터넷에 관리자 API 모양을 공개하게 된다.

### 13. 운영자 신원

- GitHub 아이디 형식은 V12 증빙 감사 `operator` CHECK와 같다. 뒤의 관리자 쓰기는 `AdminOperator.login()`을 감사 행에 그대로 넣고, 필요하면 `admin_operators(login)`을 FK로 가리킨다.
- GitHub 아이디는 대소문자를 구분하지 않는다. `lower(login)` 유니크 인덱스로 `Octocat`과 `octocat`을 두 운영자로 만들지 않는다.
- 로그에는 운영자 아이디를 남기지 않는다. 사람을 직접 가리키는 값이기 때문이다(logging/00 Decision 7). 키 ID(UUID)와 요청 ID만 남긴다.

### 법 조문 대조

| 조문 | 요구(원문 요지) | 이 설계 |
|---|---|---|
| 제5조 ③ | 접근 권한 부여·변경·말소 내역을 기록하고 3년 이상 보관 | 키 행(발급·폐기 시각)과 운영자 행(비활성 시각). 행을 지우지 않는다. 보관 기간 끝의 파기는 NSU-203 |
| 제5조 ④ | 취급자마다 계정을 따로 주고 공유하지 않음 | 운영자마다 키. runbook이 키 공유를 금지한다 |
| 제5조 ⑥ | 인증에 정해진 횟수 이상 실패하면 접근 제한 등 조치 | 관리자 포트는 SSH 안쪽에만 있다. SSH 인증 실패 제한은 NSU-129. 관리자 키는 256비트라 대입으로 찾을 수 없다 |
| 제6조 ① 1 | 접속 권한을 IP 주소 등으로 제한 | 관리자 포트를 루프백에만 연다 |
| 제6조 ② | 외부에서 정보통신망으로 접속하면 안전한 인증수단 적용 | SSH 공개키 인증(NSU-129)과 관리자 키 |
| 제7조 ① | 인증정보는 일방향 암호화해 저장 | 키의 SHA-256만 저장 |
| 제8조 ① | 접속기록 1년 이상 보관(다섯 항목) | `admin_access_records`와 SSH 접속 기록. 지우는 코드가 없다. 보관 기간은 NSU-203 |
| 제8조 ② | 점검 주기·방법·사후조치를 내부 관리계획으로 정해 이행 | runbook "접속기록 점검" 절(월 1회) |
| 제8조 ③ | 위·변조·도난·분실 방지 | 앱에 수정·삭제 경로가 없다. DB 역할 분리는 남은 위험 |

- 제5조 ①·⑥, 제6조 ②, 제8조 ①·②의 지금 문구는 2026-10-31부터 시행 중이다(부칙 <제2025-9호> 제1조). 위 조문에는 규모에 따른 예외가 없다. 규모 예외는 내부 관리계획 수립(제4조 ①)뿐이다.
- 이 시연 서비스에 고시가 그대로 걸리는지(팀이 개인정보처리자인지)는 법 판단이라 설계 세션이 정하지 않았다. 걸린다고 보고 맞추는 쪽을 권장안으로 올렸고, 사용자가 그 안을 골랐다(질문 02).
- 운영자의 runbook psql 접속에도 같은 조문이 걸릴 수 있다. NSU-80 밖이라 NSU-203으로 넘긴다.

---
## 설계

### 사용 예시

운영자는 자기 노트북에서 SSH 터널을 열고 부른다. 관리자 포트 번호(아래 `8081`)는 서버의 `ADMIN_SERVER_PORT` 값이다.

```bash
# 1) 창 하나에서 터널을 연다. 노트북 127.0.0.1:18081 → 서버 루프백 8081. 노트북 18081을 다른 프로그램이 쓰고 있으면 ssh가 바로 끝난다
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:18081:127.0.0.1:8081 <서버>

# 2) 다른 창에서 부른다. 키는 노트북 키체인에만 있고, 명령행 인자가 아니라 표준 입력으로 curl에 간다
ITEM='<내 GitHub 아이디>/<키 ID>'   # 키체인 항목 이름(runbook "키체인에 저장")
admin_get() {   # 키를 명령행 인자로 넘기지 않고 표준 입력으로 curl에 준다. 터널이 아니거나 키체인에서 못 읽으면 부르지 않는다
  local k
  # 노트북 18081에서 listen하는 프로그램이 ssh 하나일 때만 키를 보낸다. 다른 프로그램이면 키가 그쪽으로 간다
  [ "$(lsof -nP -iTCP@127.0.0.1:18081 -sTCP:LISTEN -Fc | sed -n 's/^c//p' | sort -u)" = ssh ] || { echo "127.0.0.1:18081이 ssh 터널이 아니다. 키를 보내지 않는다" >&2; return 1; }
  k=$(security find-generic-password -s nsu-admin-key -a "$ITEM" -w) || { echo "키체인 항목이 없다: $ITEM" >&2; return 1; }
  printf 'Authorization: Bearer %s\n' "$k" | curl -s -H @- "$1"
}
admin_get http://127.0.0.1:18081/api/admin/v1/artists/<artistId>
admin_get "http://127.0.0.1:18081/api/admin/v1/artists/<artistId>/evidence-events?page=0&size=20"
admin_get http://127.0.0.1:18081/api/admin/v1/artists/<artistId>/external-account-events
```

뒤의 관리자 기능(예: NSU-193 댓글 삭제)은 기반을 고치지 않고 이렇게 쓴다.

```java
@AdminApi                                                   // @RestController + OPERATOR 권한 백스톱
@RequestMapping("/api/admin/v1/comments/{commentId}")
@RequiredArgsConstructor
public class AdminCommentController {
    private final CommentModerationService moderation;

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String commentId, @AuthenticationPrincipal AdminOperator operator) {
        // operator.login()은 V12 감사 operator와 같은 형식이고 admin_operators의 기본키다. 감사 행에 그대로 넣는다
        moderation.delete(CommentId.parse(commentId), operator.login());
    }
}
```

감사 표를 가진 모듈은 admin 포트를 자기 안에서 구현한다. 표 이름은 이 클래스만 쓴다.

```java
package com.nsu.capstone.verification.externalaccount.application;

@Component
@RequiredArgsConstructor
class AdminExternalAccountLedger implements ExternalAccountLedgerSource {
    private final ExternalAccountRepository repository;

    @Override
    public List<ExternalAccountStanding> standing(UUID artistId) { ... }      // 플랫폼 계정 ID를 버린다

    @Override
    public HistoryPage<ExternalAccountEvent> history(UUID artistId, HistoryWindow window) { ... }

    // default 없는 switch: 모듈 enum에 값이 늘면 이 파일이 컴파일되지 않아 거울 enum이 어긋나지 않는다
    private static ExternalPlatform platform(ExternalAccountProvider provider) {
        return switch (provider) {
            case YOUTUBE -> ExternalPlatform.YOUTUBE;
            case SPOTIFY -> ExternalPlatform.SPOTIFY;
        };
    }
}
```

### 모듈과 패키지

```
backend/src/main/java/com/nsu/capstone/
  admin/
    auth/                                관리자 기반. NSU-104·193·145와 ADMIN-095(v1.19)가 다시 쓴다
      AdminApi.java                      public  @RestController + @PreAuthorize("hasAuthority('OPERATOR')")
      AdminAuthority.java                public  OPERATOR 상수(URL 규칙과 @AdminApi의 출처)
      AdminOperator.java                 public  인증된 운영자 record (OperatorLogin login, UUID keyId)
      OperatorLogin.java                 public  GitHub 아이디 값 타입
      AdminServerProperties.java         public  admin.server.port·address (@ConfigurationProperties record)
      AdminServerConfig.java             public  @Configuration: 관리자 커넥터
      AdminSecurityConfig.java           public  @Configuration: 두 체인, 접속기록 인터셉터 등록, @PropertySource
      AdminAuthentication.java           pkg     AdminOperator를 담는 Authentication
      AdminKeyIntrospector.java          pkg     빈이 아니다. 체인 설정이 만든다
      AdminKeyDigest.java                pkg     형식 검사 + SHA-256
      AdminKeyRepository.java            pkg     JdbcClient 조회
      AdminAccessRecorder.java           pkg     HandlerInterceptor. 빈이 아니다
      AdminAccessRecordRepository.java   pkg     JdbcClient INSERT
    artist/
      application/  AdminArtistQueryService, EvidenceLedgerSource(포트), ExternalAccountLedgerSource(포트),
                    HistoryWindow, HistoryPage
      domain/       AdminArtistView, EvidenceStanding, EvidenceEvent, ExternalAccountStanding, ExternalAccountEvent,
                    거울 enum 7개(EvidenceVerificationType, EvidenceEventType, EvidenceRevokeReason, ExternalPlatform,
                    ExternalAccountEventType, ExternalAccountActor, ExternalAccountRemovalReason)
      presentation/ AdminArtistController, dto/*
  verification/evidence/AdminEvidenceLedger.java                       pkg @Component, EvidenceLedgerSource 구현
  verification/externalaccount/application/AdminExternalAccountLedger.java   pkg @Component
  verification/externalaccount/repository/ExternalAccountRepository.java     + 감사 페이지 조회·개수(같은 모듈)
backend/src/main/resources/
  config/admin.properties                admin.server.*, springdoc.paths-to-exclude=/api/admin/**
  db/migration/V18__create_admin_operator_tables.sql   (임시 번호)
```

- 새 `src/main/java` 파일은 Lombok 규칙을 따르고 `lombok-style-files.txt`에 더한다. 이 목록은 공유 파일이라 구현을 시작할 때 지휘 세션에 알린다.
- 설정 값은 모듈 이름을 접두사로 쓰는 기존 방식(`external-account.*`, `auth.*`)을 따라 `admin.server.port`(환경변수 `ADMIN_SERVER_PORT`, 기본값 없음)와 `admin.server.address`(`ADMIN_SERVER_ADDRESS`, 기본 `127.0.0.1`)로 둔다.

### 타입 스케치

```java
package com.nsu.capstone.admin.auth;

public final class AdminAuthority {
    public static final String OPERATOR = "OPERATOR";       // 사용자 JWT의 권한은 ROLE_ + UserRole이라 겹치지 않는다
    private AdminAuthority() {}
}

@Target(ElementType.TYPE) @Retention(RetentionPolicy.RUNTIME) @Documented
@RestController
@PreAuthorize("hasAuthority('OPERATOR')")                   // AdminApiCoverageTest가 AdminAuthority.OPERATOR와 같은지 본다
public @interface AdminApi {}

/** GitHub 아이디. V12 감사 operator CHECK, V18 ck_admin_operators_login과 같은 규칙이다. */
public record OperatorLogin(String value) { /* null·형식 밖이면 IllegalArgumentException("운영자 아이디 형식이 올바르지 않다") */ }

/** 관리자 컨트롤러는 @AuthenticationPrincipal AdminOperator로 받는다. Jwt가 아니다. */
public record AdminOperator(OperatorLogin login, UUID keyId) {}

/** port가 없으면 관리자 API가 닫힌다. 1~65535 밖이면 시작하지 않는다. */
@ConfigurationProperties("admin.server")
public record AdminServerProperties(Integer port, String address) {
    public boolean isAdminPort(int localPort) { ... }      // port가 없으면 항상 false
}

/** 형식: nsuadm_ + base64url 43자. 형식 밖이면 DB를 보지 않는다. */
final class AdminKeyDigest {
    static Optional<byte[]> digestOf(String presented) { ... }   // SHA-256(UTF-8)
}

class AdminKeyRepository {                                   // @Repository, JdbcClient
    /** 키 해시로 인덱스 조회 한 번. 폐기·만료 키와 비활성 운영자는 빈 값이다. */
    Optional<AdminOperator> findActive(byte[] digest, Instant now) { ... }
}

/** 모르는·만료·폐기 키, 비활성 운영자, 사용자 JWT, 형식 밖 값은 BadOpaqueTokenException → 401. */
final class AdminKeyIntrospector implements OpaqueTokenIntrospector, OpaqueTokenAuthenticationConverter { ... }
```

```java
package com.nsu.capstone.admin.artist.application;

/** 증빙 모듈 안에서 구현한다. admin이 증빙 감사 표에 닿는 유일한 길이다. */
public interface EvidenceLedgerSource {
    List<EvidenceStanding> standing(UUID artistId);                          // 현재 기록. 없으면 []
    HistoryPage<EvidenceEvent> history(UUID artistId, HistoryWindow window); // occurredAt DESC, eventId DESC
}

/** 외부 계정 모듈 안에서 구현한다. 플랫폼 계정 ID·URL을 돌려주지 않는다. */
public interface ExternalAccountLedgerSource {
    List<ExternalAccountStanding> standing(UUID artistId);
    HistoryPage<ExternalAccountEvent> history(UUID artistId, HistoryWindow window);
}

public record HistoryWindow(int page, int size) {
    /** 문자열로 받은 page·size를 검사한다. 기본 0·20, page < 0, size < 1, size > 100, 숫자 아님은 VALIDATION_ERROR */
    public static HistoryWindow of(String page, String size) { ... }
}

public record HistoryPage<T>(List<T> items, int page, int size, long totalElements) { ... }

@Service
@RequiredArgsConstructor
public class AdminArtistQueryService {
    private final UserRepository users;                      // findAllByIdIn → UserAccountRow(id, role, status)
    private final EvidenceLedgerSource evidence;             // 구현이 없으면 시작이 실패한다
    private final ExternalAccountLedgerSource externalAccounts;

    // 세 메서드 모두 @Transactional(readOnly = true, isolation = REPEATABLE_READ). ARTIST가 아니거나 없으면 ARTIST_NOT_FOUND
    public AdminArtistView view(UUID artistId) { ... }
    public HistoryPage<EvidenceEvent> evidenceHistory(UUID artistId, HistoryWindow window) { ... }
    public HistoryPage<ExternalAccountEvent> externalAccountHistory(UUID artistId, HistoryWindow window) { ... }
}
```

```java
package com.nsu.capstone.admin.artist.domain;

public record AdminArtistView(UUID artistId, UserStatus accountStatus,
                              List<EvidenceStanding> evidence, List<ExternalAccountStanding> externalAccounts) {}
public record EvidenceStanding(EvidenceVerificationType verificationType, Instant verifiedAt) {}
/** reason == null ⇔ eventType == GRANTED (V12 CHECK와 같다). 생성자가 검사한다. */
public record EvidenceEvent(UUID eventId, UUID evidenceVerificationId, EvidenceVerificationType verificationType, EvidenceEventType eventType,
                            OperatorLogin operator, EvidenceRevokeReason reason, Instant occurredAt) {}
public record ExternalAccountStanding(ExternalPlatform platform, Instant connectedAt, Instant lastConfirmedAt) {}
/** reason == null ⇔ actor == ARTIST (V10 CHECK와 같다). 운영자 신원 열이 없다. */
public record ExternalAccountEvent(UUID eventId, UUID externalAccountId, ExternalPlatform platform,
                                   ExternalAccountEventType eventType, ExternalAccountActor actor,
                                   ExternalAccountRemovalReason reason, Instant occurredAt) {}
```

- 컨트롤러는 `artistId`·`page`·`size`를 문자열로 받는다. 그래야 형식 오류를 계약의 순서(`INVALID_ARTIST_ID` 다음 `VALIDATION_ERROR`)대로 낸다. 타입 변환을 MVC에 맡기면 메서드 본문 전에 실패해 순서를 정할 수 없다.
- 응답 DTO는 시각을 `Asia/Seoul` `OffsetDateTime` 초 단위로 내보낸다(00 §4). UUID는 소문자로 내보낸다.

### 관리자 포트와 두 체인

```java
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminServerProperties.class)
public class AdminServerConfig {
    /** port가 있을 때만 Tomcat 커넥터를 하나 더한다. server.port와 같으면 시작하지 않는다. */
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> adminConnector(AdminServerProperties admin, ...) { ... }
}

@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:config/admin.properties")
@RequiredArgsConstructor
public class AdminSecurityConfig {
    private final AdminServerProperties server;

    @Bean
    @Order(1)
    SecurityFilterChain adminSecurityFilterChain(HttpSecurity http, AdminKeyRepository keys, Clock clock,
            JsonAuthenticationEntryPoint entryPoint, JsonAccessDeniedHandler deniedHandler) throws Exception {
        AdminKeyIntrospector introspector = new AdminKeyIntrospector(keys, clock);   // 빈으로 등록하지 않는다
        http.securityMatcher(new AdminPortRequestMatcher(server))
            .authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()          // 원래 상태 코드를 지킨다
                .requestMatchers("/api/admin/**").hasAuthority(AdminAuthority.OPERATOR)
                .anyRequest().denyAll())
            .csrf(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c -> c.requestCache(new NullRequestCache()))
            .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint).accessDeniedHandler(deniedHandler))
            .addFilterAt(adminBearerFilter(introspector, entryPoint), BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    /** oauth2ResourceServer() DSL 대신 직접 등록한다. DSL은 OAuth2ProtectedResourceMetadataFilter를 인가 앞에 항상 더한다(끄는 설정 없음) */
    private static BearerTokenAuthenticationFilter adminBearerFilter(AdminKeyIntrospector introspector,
            JsonAuthenticationEntryPoint entryPoint) {
        OpaqueTokenAuthenticationProvider provider = new OpaqueTokenAuthenticationProvider(introspector);
        provider.setAuthenticationConverter(introspector);
        BearerTokenAuthenticationFilter filter = new BearerTokenAuthenticationFilter(new ProviderManager(provider));
        filter.setAuthenticationEntryPoint(entryPoint);   // 기본 BearerTokenResolver: Authorization 헤더만 읽는다
        filter.setAuthenticationFailureHandler(new AuthenticationEntryPointFailureHandler(entryPoint));
        return filter;
    }

    /** 공개 포트로 온 관리자 경로. Bearer 필터가 없어 키를 읽지 않고, 본문 없는 404만 돌려준다. */
    @Bean
    @Order(2)
    SecurityFilterChain adminPublicPortFilterChain(HttpSecurity http) throws Exception {
        http.securityMatcher(PathPatternRequestMatcher.pathPattern("/api/admin/**"))
            .authorizeHttpRequests(a -> a.anyRequest().denyAll())
            .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.NOT_FOUND)))
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS));
        return http.build();
    }

    /** @Component로 두면 @WebMvcTest 슬라이스가 스캔해 기존 슬라이스가 깨진다. 설정 클래스의 @Bean으로만 등록한다. */
    @Bean
    WebMvcConfigurer adminAccessRecordConfigurer(AdminAccessRecordRepository records, PlatformTransactionManager tm,
            UuidV7Generator ids, Clock clock) { ... }   // registry.addInterceptor(new AdminAccessRecorder(...))
    // 위 인터셉터의 트랜잭션: 전용 new TransactionTemplate(tm) + PROPAGATION_REQUIRES_NEW. 공유 TransactionTemplate 빈(REQUIRED)은 쓰지 않는다
}

/** 요청이 들어온 소켓의 포트로 고른다. 헤더(X-Forwarded-Port, Forwarded 등)는 보지 않는다. */
final class AdminPortRequestMatcher implements RequestMatcher {
    private final AdminServerProperties server;
    @Override
    public boolean matches(HttpServletRequest request) {
        try {
            return server.isAdminPort(containerRequest(request).getLocalPort());
        } catch (UnsupportedOperationException e) {
            return false;   // WebInvocationPrivilegeEvaluator의 가짜 요청(소켓 없음)은 관리자 포트가 아니다
        }
    }

    /** ForwardedHeaderFilter(framework)는 Forwarded: by= 헤더로 래퍼의 getLocalPort()까지 바꾼다. 래퍼를 벗긴다. */
    private static ServletRequest containerRequest(ServletRequest request) {
        while (request instanceof ServletRequestWrapper wrapper) {
            request = wrapper.getRequest();
        }
        return request;
    }
}
```

- 사용자 체인 `securityFilterChain`은 `@Order`가 없어 맨 뒤에 정렬된다. 그대로 둔다.
- 관리자 체인의 빈 이름은 `securityFilterChain`이 아니고 `@Primary`가 아니다. 필드 이름으로 사용자 체인을 받는 테스트가 그대로 돈다.
- `@WebMvcTest` 슬라이스는 `@Configuration` 클래스를 스캔하지 않는다. 그래서 두 설정 클래스와 그 빈(커넥터, 체인, 인터셉터 등록)이 슬라이스에 들어가지 않는다.
- 관리자 체인의 매처는 `AdminPortRequestMatcher`다. `WebInvocationPrivilegeEvaluator`(예: `UserRequestLimitCoverageIntegrationTest`의 익명 허용 검사)는 소켓이 없는 가짜 요청으로 모든 체인의 매처를 부른다. 그 요청의 `getLocalPort()`는 `UnsupportedOperationException`을 던진다. 매처는 이때 관리자 포트가 아니라고 답한다. 실제 요청은 언제나 소켓이 있으므로 관리자 경로가 열리는 길이 아니다. 가짜 요청의 `/api/admin/**`는 차단 체인의 denyAll로 간다.

### 접속기록 인터셉터

```java
/** 관리자 핸들러를 부르기 전에 접속기록을 자기 트랜잭션에서 커밋한다. 빈이 아니다. */
final class AdminAccessRecorder implements HandlerInterceptor {
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 1. @AdminApi 클래스의 HandlerMethod가 아니면 그냥 통과한다(Spring이 스스로 답하는 OPTIONS 처리기 등. 관리자 데이터를 읽지 않는다)
        // 2. 인증 주체가 AdminOperator가 아니면 AccessDeniedException → 403 ACCESS_DENIED, 기록하지 않는다
        // 3. route = 메서드 + MVC가 고른 경로 패턴, subject = 경로 변수 artistId가 정규형 UUID면(parseArtistId와 같은 검사) 그 값, 아니면 null
        // 4. RequestId.current()가 비어 있으면 IllegalStateException(기록 없이 진행하지 않는다)
        // 5. 전용 TransactionTemplate(REQUIRES_NEW)로 INSERT 한 번. 바깥 트랜잭션이 있어도 따로 커밋한다. 예외는 그대로 올려 GlobalExceptionHandler가 500으로 바꾼다
        return true;
    }
}
```

- `route`의 메서드는 실제 요청 메서드다. Spring MVC는 `HEAD`를 같은 경로의 `GET` 핸들러로 보내므로, `route` CHECK는 `@AdminApi` 핸들러에 닿을 수 있는 메서드(GET, HEAD, POST, PUT, PATCH, DELETE)를 모두 받는다. `OPTIONS`는 Spring의 처리기가 답해 1번에서 기록 없이 지나간다. 메서드 하나씩 고치지 않고 "핸들러에 닿는 메서드 = CHECK가 받는 메서드"를 모든 메서드 표본 테스트로 지킨다.
- 접속기록의 `id`는 `UuidV7Generator`, 시각은 앱 `Clock` 빈으로 만든다(기존 모듈과 같다).
- 요청 ID는 `RequestId.current()`다. 서버가 만든 UUID 문자열이라 `UUID` 열에 넣는다.
- 쓰기는 `ExternalAccountService`처럼 `TransactionTemplate`으로 경계를 드러낸다. 커넥션 풀의 auto-commit 설정에 기대지 않는다.

### 저장 (Flyway `V18`, 임시 번호)

| 표 | 열과 제약 |
|---|---|
| `admin_operators` | `login` VARCHAR(39) PK(CHECK `^[A-Za-z0-9-]{1,39}$`), `created_at`, `disabled_at` TIMESTAMPTZ. `lower(login)` 유니크 인덱스 |
| `admin_api_keys` | `id` UUID PK, `operator_login` → `admin_operators`, `key_digest` BYTEA UNIQUE(CHECK 32바이트), `created_at`, `expires_at`(CHECK `created_at` 뒤, 90일(2160시간) 이내. 일이 아니라 시간으로 더해 세션 시간대의 일광절약시간과 상관없이 같은 길이다), `revoked_at`. 인덱스 `(operator_login)` |
| `admin_access_records` | `id` UUID PK, `operator_login` → `admin_operators`, `api_key_id` → `admin_api_keys`, `request_id` UUID, `route` VARCHAR(200)(CHECK 메서드 + `/api/admin/`), `subject_user_id` UUID(FK 없음), `occurred_at`. 인덱스 `(subject_user_id, occurred_at)`, `(operator_login, occurred_at)`, `(api_key_id)` |

```sql
-- 운영자 신원, 키, 관리자 API 접속기록(ADR admin_system/00). 앱은 앞의 두 표를 읽기만 하고 접속기록은 추가만 한다.
-- 새 표 세 개만 만든다. 기존 표를 가리키는 FK가 없어 기존 표 잠금이 없다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE admin_operators (
    login VARCHAR(39) PRIMARY KEY,                       -- GitHub 아이디. 증빙 감사 operator와 같은 형식
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    disabled_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT ck_admin_operators_login CHECK (login ~ '^[A-Za-z0-9-]{1,39}$')
);
-- GitHub 아이디는 대소문자를 구분하지 않는다. Octocat과 octocat을 두 운영자로 만들지 않는다.
CREATE UNIQUE INDEX uk_admin_operators_login_ci ON admin_operators (lower(login));

CREATE TABLE admin_api_keys (
    id UUID PRIMARY KEY,
    operator_login VARCHAR(39) NOT NULL REFERENCES admin_operators (login),
    key_digest BYTEA NOT NULL,                           -- SHA-256(키). 키 원문은 저장하지 않는다
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_admin_api_keys_digest UNIQUE (key_digest),      -- 요청마다 쓰는 조회 인덱스이기도 하다
    CONSTRAINT ck_admin_api_keys_digest_length CHECK (octet_length(key_digest) = 32),
    CONSTRAINT ck_admin_api_keys_lifetime CHECK (
        expires_at > created_at AND expires_at <= created_at + INTERVAL '2160 hours')
);
CREATE INDEX ix_admin_api_keys_operator ON admin_api_keys (operator_login);

CREATE TABLE admin_access_records (
    id UUID PRIMARY KEY,
    operator_login VARCHAR(39) NOT NULL REFERENCES admin_operators (login),
    api_key_id UUID NOT NULL REFERENCES admin_api_keys (id),
    request_id UUID NOT NULL,
    route VARCHAR(200) NOT NULL,                         -- 예: GET /api/admin/v1/artists/{artistId}
    subject_user_id UUID,                                -- 대상 아티스트. 계정 파기 뒤에도 기록을 남기려고 FK를 두지 않는다
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_admin_access_records_route CHECK (route ~ '^(GET|HEAD|POST|PUT|PATCH|DELETE) /api/admin/')
);
CREATE INDEX ix_admin_access_records_subject ON admin_access_records (subject_user_id, occurred_at);
CREATE INDEX ix_admin_access_records_operator ON admin_access_records (operator_login, occurred_at);
CREATE INDEX ix_admin_access_records_api_key ON admin_access_records (api_key_id);
```

- `SET LOCAL lock_timeout`은 NSU-155 규칙(5초 이하)과 V7·V10 선례(3초)를 따른다. 새 빈 표만 만들어 15초를 넘는 작업이 없으므로 `statement_timeout`은 두지 않는다.
- 키 `id`는 runbook이 `uuidv7()`로 만든다(증빙 runbook과 같다). 접속기록 `id`는 앱이 `UuidV7Generator`로 만든다.
- `subject_user_id`에 `users` FK를 두지 않는다. 탈퇴해도 `users` 행은 `WITHDRAWN`으로 남는다(authentication/02 D1). 그래도 접속기록이 사용자 행의 수명에 묶이지 않게 하고 `users` 잠금을 피하려고 FK를 두지 않는다. 탈퇴해도 접속기록은 보관 기간 동안 남긴다(제8조 ①). NSU-167에 이 표를 파기 대상에서 빼 달라고 넘긴다.
- 운영자·키 행은 지우지 않는다. 폐기·비활성화는 시각 열을 채우는 UPDATE다. 접속기록이 키와 운영자를 FK로 가리키므로 실수로 지우려 해도 DB가 막는다. 보관 기간 끝의 파기 순서는 NSU-203이 정한다.
- 번호는 지휘 세션이 정한 V18(임시)이다. 머지 직전에 main 최대 + 1로 다시 맞춘다. 이 저장소는 Flyway `outOfOrder`를 켜지 않았다(10 "저장" 절).
- 되돌리기: 새 표 세 개만 만들고 기존 표와 데이터를 바꾸지 않는다. 앱을 이전 버전으로 되돌려도 표는 지우지 않는다. 이전 앱은 이 표를 읽지 않는다. 접속기록은 보관 의무가 있어 지우지 않는다.

설계 단계 검사(`supabase-postgres-best-practices`) 결과는 다음과 같다.

| 규칙 | 결과 |
|---|---|
| 기본키(`schema-primary-keys`) | 키와 접속기록은 시간순 UUIDv7. 운영자는 자연키(GitHub 아이디)이고 행이 몇 개뿐이다 |
| FK 인덱스(`schema-foreign-key-indexes`) | `admin_api_keys.operator_login`, `admin_access_records`의 `operator_login`(복합 인덱스 첫 열)·`api_key_id`에 인덱스가 있다 |
| 제약(`schema-constraints`) | 아이디 형식, 해시 길이, 키 수명, 경로 형식을 CHECK로 DB가 강제한다 |
| 자료형(`schema-data-types`) | 시각은 `TIMESTAMPTZ`, 해시는 `BYTEA`, 요청 ID는 `UUID`. 문자열은 기존 마이그레이션처럼 `VARCHAR(n)` + CHECK |
| 잠금(`lock-short-transactions`) | 기존 표를 건드리지 않는다. 접속기록 INSERT는 한 문장짜리 트랜잭션이다 |
| 권한(`security-privileges`) | 앱 DB 계정이 이 표를 고치고 지울 수 있다. 역할 분리는 하지 않았다(남은 위험) |

### 에러 순서

| 순서 | 포트 | 조건 | 응답 |
|---|---|---|---|
| 1 | 공개 | `/api/admin/**` 전부 | 404, 본문 없음 |
| 2 | 관리자 | 헤더 없음, 형식 밖 값, 모르는·만료·폐기 키, 비활성 운영자의 키, 사용자 JWT | 401 `AUTHENTICATION_REQUIRED` |
| 3 | 관리자 | 인증됐지만 `/api/admin/**` 밖 경로 | 403 `ACCESS_DENIED` |
| 4 | 관리자 | 접속기록 저장 실패 | 500 `INTERNAL_SERVER_ERROR` |
| 5 | 관리자 | `artistId`가 정규형 UUID가 아님(축약형 포함) | 400 `INVALID_ARTIST_ID` |
| 6 | 관리자 | `page`·`size`가 숫자가 아니거나 범위 밖 | 400 `VALIDATION_ERROR` |
| 7 | 관리자 | 계정이 없거나 `ARTIST`가 아님 | 404 `ARTIST_NOT_FOUND` |

- 1번의 404는 보안 필터가 직접 쓴다. 00 §8의 에러 형식 밖이다. 공개 포트에 관리자 API가 있다는 것도 알리지 않으려는 것이다. 계약 12 §1에 예외로 적는다.
- 새 `ErrorCode`는 없다.
- 이 표 밖의 세 경우는 계약 12 §1.4를 따른다. 사용자 인증이 관리자 핸들러에 닿을 때의 백스톱 403, 관리자 키로 부른 없는 경로·메서드(404, 405, 본문은 계약 아님), 컨테이너가 보안 필터 전에 거절하는 요청(`TRACE`, 비정규 경로)이다. 본문 상한 `413`의 자리는 00 §12가 정한다.

### 테스트 기준 (구현 PR)

API가 돌려주는 값과 순서는 계약 [12 §6](../../api/12_admin_artist_view.md)이 기준이다. 아래는 구조와 경계의 기준이다.

| 기준 | 근거 |
|---|---|
| 공개 포트로 온 `/api/admin/**`는 유효한 키가 있어도 본문 없는 404다. 키 조회와 접속기록이 일어나지 않는다. `X-Forwarded-Port`·`X-Forwarded-Host`·`Forwarded`(`by="_x:<관리자 포트>"` 포함) 헤더로 관리자 포트를 흉내 내도 같다. 컨테이너·firewall이 거절하는 요청(`TRACE`, `;` 경로)은 관리자 경로가 아닌 같은 요청과 상태·본문이 같고 접속기록이 없다 | 4번 |
| 관리자 포트를 설정하지 않으면 커넥터가 없고 관리자 경로는 404다. 공개 포트와 같거나 1~65535 밖이면 앱이 시작하지 않는다. 관리자 주소를 해석할 수 없으면(`"127.0.0.1 "`, `"'127.0.0.1'"`, 없는 호스트 이름) 앱이 시작하지 않는다 | 4번 |
| 실제 서버(`RANDOM_PORT` + `TestSocketUtils.findAvailableTcpPort()`로 잡은 관리자 포트)에서 두 포트로 요청해도 위 기준이 성립한다. MockMvc 테스트는 `localPort`를 관리자 포트로 바꿔 보낸다 | 4번 |
| 관리자 포트에서 `/api/admin/**` 밖 경로(사용자 API, `/actuator/health`, `/v3/api-docs`, `/.well-known/oauth-protected-resource`)는 키 없이 401, 유효한 키로 403이다 | 4번 |
| `FilterChainProxy`의 순서가 관리자 체인, 공개 포트 차단 체인, 기존 `securityFilterChain`이다. 관리자 체인에 CSRF·로그아웃·폼 로그인·Basic·`OAuth2ProtectedResourceMetadataFilter`가 없고 Bearer 필터가 있다. 세션은 만들지 않는다: `STATELESS` 정책이라 `SessionManagementFilter`는 체인에 있지만, 관리자 요청 뒤 `HttpSession`이 없고 응답에 `Set-Cookie`가 없다. 차단 체인에는 Bearer 필터가 없다 | 4·6번 |
| `WebInvocationPrivilegeEvaluator`의 가짜 요청(소켓 없음)으로 관리자 체인 매처를 불러도 예외가 나지 않고 관리자 포트가 아니라고 답한다. `UserRequestLimitCoverageIntegrationTest`가 고치지 않고 통과한다 | 4·12번 |
| 사용자 JWT는 관리자 포트에서 401이고 관리자 키는 인증이 필요한 사용자 API에서 401이다. 쿼리·폼으로 보낸 키는 401이다. 응답에 `Set-Cookie`가 없다 | 6번 |
| 만료·폐기 키와 비활성 운영자의 키는 401이다. UPDATE 바로 다음 요청부터 걸린다(`Clock`을 옮겨 확인) | 5번 |
| `AdminApiCoverageTest`: `/api/admin/` 아래 모든 핸들러가 `@AdminApi` 클래스에 있다. `@AdminApi` 경로는 모두 `/api/admin/v1/`로 시작한다. `@PreAuthorize` 문자열이 `AdminAuthority.OPERATOR`와 같다. 목록은 `RequestMappingHandlerMapping`에서 만든다 | 3·7번 |
| 백스톱: 모든 `@AdminApi` 핸들러를 사용자 인증(`JwtAuthenticationToken`, `ROLE_ARTIST`)으로 부르면 거절된다 | 7번 |
| 관리자 요청 하나에 접속기록 한 행이 생기고 열 값이 맞다. 401과 공개 포트 404는 행을 만들지 않는다. `artistId`가 정규형 UUID가 아니면(축약형 포함) 응답은 400이고 행의 `subject_user_id`는 `null`이다 | 8번 |
| 접속기록 저장이 실패하면 500이고 서비스와 포트가 호출되지 않는다 | 8번 |
| 관리자 키로 GET·HEAD·POST·PUT·PATCH·DELETE·OPTIONS·TRACE를 보내도 500이 없다. `HEAD`는 `GET`과 같은 상태이고 `HEAD` 행을 남긴다. `OPTIONS`는 행을 남기지 않는다 | 8번 |
| 바깥 트랜잭션 안에서 관리자 요청을 처리해도 접속기록은 따로 커밋된다. 조회가 실패해 롤백돼도 행이 남는다 | 8번 |
| 기존 `@WebMvcTest` 슬라이스 3개가 고치지 않고 통과한다 | 8번 |
| `OperatorLogin`의 허용·거절 표본이 `ck_admin_operators_login`, V12 `operator` CHECK와 같은 판정을 낸다 | 13번 |
| runbook의 등록·발급·교체·폐기·비활성화 SQL을 실제 PostgreSQL에서 `psql -f`와 같은 경로로 돌린다. 발급한 키는 인증되고 폐기한 키는 안 된다. 폐기를 두 번 해도 바뀌는 것이 없다. 90일 넘는 키는 DB가 거절한다. 발급과 운영자 비활성화를 두 연결에서 겹쳐 실행해도 비활성 운영자에게 폐기되지 않은 키가 남지 않는다(발급 SQL의 `FOR SHARE OF o`). runbook의 예시 값은 DB가 거절하거나(형식 밖 아이디·해시) 아무것도 바꾸지 않는다(0행) | 5번 |
| 증빙 거울 enum(종류, 사건, 취소 사유)이 V12 CHECK 값과 같다(`pg_get_constraintdef` 대조). 외부 계정 거울 enum은 `default` 없는 `switch`로 컴파일이 지킨다 | 10번 |
| admin 밖 `src/main` 파일은 admin 포트를 구현하는 클래스만 admin 타입을 쓴다(리플렉션으로 확인). 두 스캔 테스트는 고치지 않고 통과한다 | 10번 |
| 공개 `/v3/api-docs`에 `/api/admin`으로 시작하는 경로와 `Admin`으로 시작하는 스키마가 없다. `OpenApiDocsIntegrationTest`는 고치지 않고 통과한다 | 11번 |
| 이력 페이지의 `items`와 `totalElements`가 같은 스냅샷이다. 두 조회 사이에 다른 트랜잭션이 행을 넣어도 둘이 맞는다 | 9번 |
| 로그에 키 값과 운영자 아이디가 나오지 않는다 | 13번, logging/00 |

구현의 첫 테스트로 확인할 것(architect에서 확인하지 못함):

- 두 체인 구성에서 컨테이너 수준 오류(예: `GET` 전용 경로에 `POST`)가 `/error` 재전송에서 401로 바뀌지 않는지. 계약 12 §1.4는 404·405로 적었다. 결과가 다르면 계약을 고친다.
- 한 읽기 전용 트랜잭션에서 JPA(`UserRepository`)와 `JdbcClient`가 같은 스냅샷을 쓰는지.

---
## Synthesis decision (architect)

- 절차: pstack architect(checkpoint). Phase A는 코드 탐색 3개와 결정 근거 조사 2개(Sonnet high)를 Opus high가 정리했다. Phase B는 후보 2개(Opus high)다. 후보 1의 관점은 "공개 인터페이스를 가장 작게", 후보 2의 관점은 "데이터 모델과 소유권 먼저"였다.
- 교차 심판: **Codex**(gpt-6.2-sol high, `arena-judge.sh` 정상 종료)가 후보를 A·B로 가려 채점했다. 후보 2가 22 : 21로 이겼다. Opus 대체 심판이 아니다.
- 두 후보는 경로, 체인 분리, opaque 키, 401 처리, 공유 파일 무변경, 모듈 포트 방향이 같았다. 갈린 곳은 자격 증명 저장 위치와 이력 API 모양이다. 저장 위치는 점수 차가 1점이고 마이그레이션이 걸려 사람 판단(질문 02-2)으로 올렸다. 사용자는 DB 표(가)를 골랐다. 이력 API 모양은 계약 점수 4:2로 후보 2가 이겨 기술 확정이다.
- 후보 2를 기반으로 후보 1에서 세 가지를 옮겨 왔다. 경로 기준 문서 제외(`paths-to-exclude`), 경로·체인·타입 격리 테스트(`AdminApiCoverageTest`), 한 응답 한 스냅샷이다.
- 심판이 찾은 결함과 고친 방법:

| 결함 | 고친 방법 |
|---|---|
| admin 포트 Javadoc에 모듈 패키지 이름이 있어 스캔 테스트가 깨진다 | admin 패키지 문서에는 "증빙 모듈 안에서 구현한다"처럼 쓰고 이름을 쓰지 않는다 |
| runbook의 `psql -c`에서 `:'변수'`가 치환되지 않는다 | `\set` + `psql -f`로 쓰고, runbook 테스트가 같은 실행 경로를 확인한다 |
| 증빙 현재 기록의 SQL 정렬과 계약 정렬이 다르다 | 계약을 `VerificationType` 선언 순서로 정하고 앱에서 정렬한다 |
| 현재 플랫폼 연결을 공개 Verification과 같다고 설명했다 | 이름을 "현재 플랫폼 연결"로 하고 차이를 적는다 |
| 이력 페이지의 행과 개수가 다른 시점 값이다 | 한 읽기 전용 트랜잭션(`REPEATABLE READ`) |
| introspector를 `@Component`로 두면서 빈이 아니라고 설명했다 | 빈으로 등록하지 않고 체인 설정에서 만든다 |
| "관리자 키는 `/api/v1`에서 항상 401" | "인증이 필요한 사용자 API에서 관리자 키를 인정하지 않는다"로 고쳤다 |
| UUID 대소문자 | 입력은 대소문자를 모두 받고(`parseArtistId`), 출력은 소문자다 |
| 시간 형식 | 00 §4대로 `+09:00` 초 단위 |

- architect 뒤에 바뀐 것: 고시 본문을 확인하고 질문 02를 다시 물었다. 사용자가 권장안(가)을 골라 네 가지가 architect 합의와 다르다.
  - 관리자 체인을 경로가 아니라 포트로 고른다.
  - 공개 포트 차단 체인을 더한다. 그래서 공개 포트에서 사용자 JWT로 관리자 경로를 부르면 401이 아니라 404다.
  - 접속기록 표와 인터셉터를 더한다.
  - 마이그레이션 표가 두 개에서 세 개가 된다.

---

## 버린 선택지

**범위 (사용자 결정, 질문 01)**

| 선택지 | 버린 이유 |
|---|---|
| 01-1 B: 요약에 공연 결과 항목 목록(지금은 `[]`) | 공연 결과 원장이 없어 늘 빈 목록이다. 원장 이슈가 모양을 정한 뒤 필드 추가로 더할 수 있다 |
| 01-1 C: 계정 상태와 현재 기록만, 이력 없음 | 증빙 취소·외부 계정 해제의 경위(누가, 왜, 언제)를 운영자가 볼 수 없다. `AUDIT-099` 감사 기록을 쓰는 곳이 없다 |
| 01-2 나: `REPUTATION_MANIPULATION_SUSPECTED` 생성 조건을 이 이슈에서 | 조건(무엇을 의심으로 보는지)이 제품 정책이라 Human Confirm이 먼저다. 이 이슈의 API 모양과 무관하다 |

**인증**

| 선택지 | 버린 이유 |
|---|---|
| `UserRole`에 `ADMIN` 추가, 같은 JWT 키 | `ADMIN-094`가 운영자를 별도 시스템으로 둔다. `ck_users_role`과 모든 `UserRole.valueOf`가 넓어진다 |
| 별도 HS256 관리자 JWT(환경변수 키) | 서명 키를 가진 사람이 아무 운영자나 만들 수 있다. 운영자별 폐기에 거부 목록 표가 다시 필요하다 |
| 환경변수 키 목록(질문 02-2 나) | 마이그레이션이 없다. 대신 폐기·교체에 재시작이 필요하고, 운영자 신원이 배포 설정에 있어 FK 대상이 되지 못하며, 권한 내역(제5조 ③)이 남지 않는다 |
| 로그인 엔드포인트(비밀번호 + TOTP) | 운영자 두 명을 위해 해시, 잠금, 요청 한도, 복구를 모두 만든다. 나중에 키를 얻는 다른 방법으로 더할 수 있다 |
| 외부 IdP(GitHub OAuth, Google OIDC) | GitHub 토큰은 요청마다 GitHub API 호출이 필요하다. 팀 Google Workspace가 없다. 운영자 신원을 GitHub 아이디로 둬 이 길을 열어 둔다 |
| mTLS, API 게이트웨이 | 배포·TLS 종료 설계가 아직 없다(ADR-006, NSU-150) |

**네트워크와 접속기록**

| 선택지 | 버린 이유 |
|---|---|
| 경로만으로 체인 고르기, nginx `/api/` 아래로 공개(architect 원안, 질문 02-1 다) | 인터넷에서 키를 시험해 볼 수 있다. 제6조 ① 1의 접속 제한이 없다 |
| 별도 관리자 서버·앱 | `ARCH-113`·`ARCH-115`(2-Server, MSA 금지)와 어긋난다 |
| 접속기록을 앱 로그 한 줄로(질문 02-1 나) | 기록 실패를 요청 거절로 묶을 수 없고, 대상·운영자별 점검을 SQL로 할 수 없다. 보관도 로그 순환에 달린다 |
| 보안 필터에서 기록 | 필터 단계에서는 경로 패턴과 대상 `artistId`를 아직 모른다 |
| 응답 뒤(`afterCompletion`)에 기록 | 기록이 실패해도 응답은 이미 나갔다. 기록 없는 조회가 생긴다 |
| 조회 트랜잭션 안에서 기록 | 조회는 읽기 전용 트랜잭션이다. 조회가 실패하면 기록도 롤백된다 |

**계약**

| 선택지 | 버린 이유 |
|---|---|
| `/api/v1/admin/...` | 사용자 API의 접두사·버전에 묶인다. 사용자 체인의 `/api/v1/**` 규칙이 나중에 덮을 수 있다 |
| 이력을 요약에 넣은 엔드포인트 하나 | 이력은 끝이 없어 00 §5를 깨거나 임의로 잘라야 한다 |
| 두 감사 표를 합친 이력 목록(최근 200건 + `isHistoryTruncated`, 후보 1) | 200건 이전을 볼 방법이 없다. 새 이력마다 중앙 enum이 바뀐다(심판 계약 4:2) |
| 공개 판정 재사용(`currentVerifications`, 후보 1) | 관리자에게 필요한 확인 시각과 연결 시각이 없다 |
| 관리자 경로에서 사용자 JWT에 403 | 관리자 영역은 사용자 토큰을 인증하지 않는다. 403은 관리자 경로가 있다고 알려 준다 |
| 공개 OpenAPI에 관리자 API 포함 | 익명에게 열린 `/v3/api-docs`에 관리자 스키마가 실린다 |
| 문서 제외를 패키지로(`packages-to-exclude`, 후보 2) | 보안 경로와 문서 노출 기준이 다른 축이 된다. 경로 기준으로 바꿨다 |

**모듈 경계**

| 선택지 | 버린 이유 |
|---|---|
| 스캔 테스트에 admin 예외를 두고 표를 직접 읽기 | 10 9번과 external_links/00 3번의 강제를 예외로 뒤집는다 |
| 모듈마다 자기 관리자 엔드포인트 | 관리자 응답 타입이 공개 DTO 옆에 놓여 "관리자 값은 공개 DTO에 없다"를 패키지 테스트로 지킬 수 없다 |
| `VerificationSource`에 이력 메서드 추가 | 공개 포트에 두 번째 뜻이 생긴다. source 하나가 실패하면 전체가 실패한다 |
| 이력에서 현재 상태 계산 | NSU-167·NSU-185가 감사 행을 지우면 어긋난다 |

---

## Consequences

- 뒤의 관리자 기능은 `@AdminApi` 클래스에 엔드포인트를 두고 `@AuthenticationPrincipal AdminOperator`를 받는다. 접속기록은 인터셉터가 자동으로 남긴다.
- 뒤의 관리자 쓰기가 증빙 기록을 바꾸면 runbook과 같은 잠금과 사건 수 검사를 따른다(10 "동시성").
- 첫 관리자 쓰기 이슈가 요청 한도를 정한다. `UserRequestLimitCoverageIntegrationTest`는 쓰기 엔드포인트에 `@UserRequestLimit`를 요구하는데, 그 advice는 사용자 JWT를 전제한다.
- 운영 부담: 운영자를 등록하고 키를 발급·교체·폐기한다(runbook). 키는 최대 90일, 기본 30일마다 바꾼다. 접속기록을 월 1회 점검한다. 조회할 때마다 SSH 터널을 연다.
- SSOT를 고치지 않는다(2번).
- 다른 문서가 NSU-80을 관리자 화면·취소로 적은 곳이 있다(external_links/00 18·134·707행, 07 253·258행, 10 109·138·147행). 그 ADR을 쓸 때의 계획이다. 이 ADR은 범위를 조회와 인증 기반으로 정했다. 화면은 범위 밖이고, 취소·중단 쓰기는 NSU-104·NSU-145가 맡는다. 그 ADR들은 고치지 않는다.
- public-api-scout: 외부 데이터·서비스가 필요 없는 기능이라 실행하지 않았다.

### 넘기는 일

| 이슈 | 넘기는 것 |
|---|---|
| NSU-129(2026-12-02 이슈 댓글로 전달) | 관리자 포트를 서버 밖에 열지 않는다(nginx가 넘기지 않음, 컨테이너 포트는 호스트 루프백에만 게시). `ADMIN_SERVER_PORT`·`ADMIN_SERVER_ADDRESS` 설정. SSH는 공개키 인증만 쓰고 비밀번호 로그인을 끈다. SSH 계정을 운영자마다 따로 두고(공유 계정 금지), SSH 접속 기록(계정, 출발 IP, 접속·종료 시각)을 1년 이상 보관한다(질문 03) |
| NSU-203 | 접속기록 보관 기간 끝의 파기, 운영자·키 행 보관(3년 이상, 제5조 ③), 시연 서버 초기화(DB·SSH 로그)와 제8조 보관의 관계, 운영자 DB 직접 접속(runbook `psql`)의 접속기록, 겹친 SSH 세션 탐지 기준과 그 결과(후보 IP·확인 결과)의 보관(질문 03) |
| NSU-167(2026-12-02 이슈 댓글로 전달) | 탈퇴 파기 표(authentication/02 D4)에 `admin_access_records`·`admin_operators`·`admin_api_keys`를 "남긴다"로 적는다(제8조·제5조 ③ 보관) |
| NSU-133 | 개인정보처리방침에 운영자 접근과 접속기록 보관을 적을지 |
| NSU-104(2026-12-02 이슈 댓글로 알림) | takedown을 관리자 API로 옮길 때 외부 계정 감사 표에 운영자 열을 더할지 |
| NSU-193, NSU-145(2026-12-02 이슈 댓글로 알림), `ADMIN-095` v1.19 | 관리자 기반을 그대로 쓴다 |
| NSU-202 | 공연 결과 추적 항목, `REPUTATION_MANIPULATION_SUSPECTED` 생성 조건(질문 01-2) |

### 재사용한 것

- 계정 상태: `UserRepository.findAllByIdIn` → `UserAccountRow`. 경로 검사: `ArtistReadAccess.parseArtistId`.
- 에러 응답: `JsonAuthenticationEntryPoint`, `JsonAccessDeniedHandler`, `GlobalExceptionHandler`(`AccessDeniedException` → 403, 그 밖 → 500).
- Spring Security opaque token 지원. 리소스 서버 스타터가 이미 있어 의존성을 더하지 않는다.
- `@EnableMethodSecurity`(기존 `SecurityConfig`)와 `@PreAuthorize`.
- `UuidV7Generator`, `Clock` 빈, `RequestId.current()`, `TransactionTemplate`(접속기록 전용 인스턴스는 `EventRegistrationService`처럼 직접 만든다).
- 설정 클래스의 `@Bean WebMvcConfigurer`와 모듈 설정 파일 `@PropertySource`(`ExternalAccountConfig` 선례).
- `VerificationSource`와 같은 방향의 포트, `JdbcClient` 읽기(`ExternalAccountRepository`).
- runbook의 `\set` + `psql -f`와 runbook SQL을 실제 DB에서 돌리는 테스트(증빙 runbook).
- springdoc `paths-to-exclude`.

### 뺀 것

- 관리자 쓰기, 관리자 화면, 운영자별 권한 범위, 로그인 엔드포인트, 키 발급 API, 관리자 요청 한도, 접속기록 조회 API(점검은 runbook SQL로 한다).
- 공연 결과 항목, `REPUTATION_MANIPULATION_SUSPECTED`, 실명 본인확인 정보, 증빙 원본, 플랫폼 계정 ID·URL.
- 접속기록 변경을 막는 DB 트리거와 DB 역할 분리.

### 남은 위험

1. DB에 쓸 수 있는 사람은 운영자 키를 만들고 접속기록을 고칠 수 있다(제8조 ③). DB 역할 분리는 하지 않았다.
2. 고시가 이 시연 서비스에 그대로 걸리는지는 법 판단이다(질문 02). 시연 서버 초기화는 접속기록도 지운다. NSU-203이 정한다.
3. 관리자 포트 주소를 `0.0.0.0`으로 두고 컨테이너 포트를 호스트 전체에 게시하면 경계가 무너진다. 배포 설정(NSU-129)이 지키고, 앱은 시작할 때 WARN만 남긴다.
4. 필드 이름으로 사용자 체인을 받는 기존 테스트는 암묵적인 대체 주입에 기댄다. 빈 이름을 바꾸면 그 테스트가 크게 실패한다(조용히 바뀌지 않는다).
5. `/error` 재전송과 한 스냅샷 읽기는 구현의 첫 테스트로 확인한다.
7. 운영자가 규칙을 어기고 다른 IP에서 터널을 겹쳐 열면 그 시간 요청의 접속지는 후보 IP 여럿이다. 월 점검이 찾고 운영자 확인 결과로 남긴다. 막지는 못한다(질문 03 가).
6. 비활성화한 운영자를 되살리는 절차가 없다. 같은 사람이 다시 운영자가 되려면 이 ADR과 runbook을 고치는 이슈가 필요하다.
