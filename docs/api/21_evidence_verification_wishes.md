# 증빙 확인 희망 항목 API

아티스트가 운영자의 증빙 확인을 받고 싶은 항목(증빙 확인 희망 항목)을 마이페이지에서 저장하고, 다시 보고, 지우는 API다. 희망 항목은 아티스트의 의사 표시다. 접수도 Verification도 아니며, Trust Profile과 확인 배지를 바꾸지 않는다. 희망 항목은 그 아티스트 본인만 본다.

- 구현 이슈: NSU-145(GitHub #212)의 1단계. 이슈는 닫지 않는다
- 요구사항: SSOT `TRUST-142`(선택 Trust Verification 후보. EVENT_PARTNER 검증 요소는 별도 정책 확정 전까지 추가하지 않는다), `TRUST-142`·`ADMIN-095` v1.24 초안(팀 확인 전. 증빙 접수 창구와 서류 보관은 NSU-145가 정한다), `TRUST-143`(Trust Signal과 Matching Score 분리), `ADMIN-095` v1.17(관리자 권리 검증 없음), `SEC-118` v1.28(서류 원본을 열기 전 바이러스 검사), `AUTH-162`(탈퇴 때 DB 개인정보 즉시 파기, `SUSPENDED`는 파기하지 않음), `SEC-120`(개인정보 최소화). 이 계약이 더하는 요구사항 문구는 SSOT 초안으로 올린다(ADR "SSOT 반영")
- 결정 기록: [artist_trust_architecture/11 증빙 확인 희망 항목](../adr/artist_trust_architecture/11_evidence_verification_wishes.md)(D47). 운영자가 남기는 증빙 확인 기록은 [artist_trust_architecture/10](../adr/artist_trust_architecture/10_evidence_verification_records.md)(D46)이다
- 관련 계약: [01 Trust Profile](./01_trust_profile.md) §2·§3(본인 조회)·§4.3(`verifications`)·§7(내부 일괄 조회), [18 관심 아티스트](./18_saved_artists.md)(항목별 `PUT`·`DELETE`, 삽입 가드와 탈퇴 트리거의 본보기), [09 아티스트 프로필](./09_artist_profile.md) §4.1(정지된 계정의 쓰기)
- 용어: [용어집 (CONTEXT)](https://linear.app/nsu-capstone/document/용어집-context-475370673105). "증빙 확인 희망 항목" 항목은 이 PR과 함께 더하도록 요청한다(ADR "넘기는 것"). 피하는 말은 검증 신청, 인증 요청, 검토 접수, 서류 제출이다
- 공통 규칙: [00_conventions.md](./00_conventions.md). 에러 형식과 공통 `code`는 [ADR-007](../adr/ADR-007-spring-backend-global-exception-handling.md)을 따른다. Scalar 태그 이름은 `증빙 확인 희망 항목`이다(00 §10.1 목록에 더한다)

> 상태: Proposed. 2026-12-12 NSU-145 설계 세션(design-nsu-145)에서 정했다. 범위(희망 항목 저장만)와, 희망 항목만으로 Trust Profile과 확인 배지가 바뀌지 않음을 테스트로 강제하는 것은 2026-12-12 지휘 세션 결정이다. 문서 번호 21은 임시이고, 머지 직전에 지휘 세션이 정한다.

---

## 0. 범위

| 이 문서가 정한다 | 이 문서가 정하지 않는다 |
|---|---|
| 희망 항목의 조회·저장·삭제(§1~§4) | 서류 받기, 운영자 확인 절차, 처리 상태(NSU-145 다음 단계, ADR 13번) |
| 받는 항목 값(§1) | Trust Profile의 `verifications`와 확인 배지(바꾸지 않는다, §7) |
| 응답 상태와 오류, 검사 순서, 요청 한도(§5) | 행사 관계자의 희망 항목(받지 않는다, `TRUST-142`) |
| 저장, 동시성, 정지·탈퇴 처리(§6) | 탈퇴 기능 자체(탈퇴 API, 상태 변경, 토큰 무효화. NSU-167) |
| 로그와 개인정보(§7), 화면이 바꿀 것(§9), 테스트 기준(§10) | 처리방침 개정(NSU-165) |

## 1. 엔드포인트

| 동작 | 메서드·경로 | 호출 주체 | 성공 |
|---|---|---|---|
| 조회 | `GET /api/v1/me/evidence-verification-wishes` | ARTIST(계정 상태 무관) | `200` + 목록(§2) |
| 저장 | `PUT /api/v1/me/evidence-verification-wishes/{verificationType}` | `ACTIVE` ARTIST | `204` |
| 삭제 | `DELETE /api/v1/me/evidence-verification-wishes/{verificationType}` | ARTIST(계정 상태 무관) | `204` |

- 모든 요청에 `Authorization: Bearer {accessToken}`이 필요하다(00 §7).
- `/me` 경로의 대상은 토큰의 `sub` 사용자다(00 §1).
- `verificationType`은 다음 세 값 중 하나다. Trust Profile `verifications[].type`(01 §4.3)과 같은 값이다.

| 값 | 화면에서 부르는 이름 | 01 §4.3의 뜻 |
|---|---|---|
| `BUSINESS_REGISTRATION` | 사업자등록 | 운영자가 사업자등록 사실을 확인해 남긴 증빙 확인 기록이 있음 |
| `PERFORMANCE_PARTICIPATION` | 실연 참여 | 운영자가 실연 참여 사실을 확인해 남긴 증빙 확인 기록이 있음 |
| `OFFICIAL_ACTIVITY` | 공식 발매·공연 활동 | 운영자가 공식 발매 또는 공연 활동 사실을 확인해 남긴 증빙 확인 기록이 있음 |

- 값은 대소문자를 구분해 위 셋만 받는다. 다른 값은 `400 INVALID_VERIFICATION_TYPE`이다(§5).
  - `IDENTITY`·`EXTERNAL_ACCOUNT`·`COPYRIGHT`도 받지 않는다. 이 셋은 Trust Profile 항목이지만 운영자 확인이 아니라 각자의 경로(08 본인확인, 06 외부 계정 연결, 04 곡 등록)가 만든다(ADR 2번).
  - 소문자(`business_registration`)와 kebab-case(`business-registration`)도 받지 않는다. 한 값의 철자는 하나다.
- 경로의 값은 응답의 `verificationType`과 철자가 같은 UPPER_SNAKE다. 00 §2의 소문자 kebab-case는 고정된 경로 조각의 규칙이고, `{verificationType}`은 `{artistId}`처럼 값이다. enum 값은 00 §2대로 UPPER_SNAKE다(ADR 12번). 그래서 화면은 목록 응답의 값을 그대로 경로에 넣는다.
- 저장과 삭제는 요청 본문을 받지 않는다. 본문을 보내도 읽지 않는다. 본문 크기 상한은 00 §12 그대로다.
- 저장은 멱등이다. 이미 저장한 항목을 다시 저장하면 `204`이고 처음 저장한 시각(`wishedAt`)이 그대로다. 같은 요청이 두 번 반영돼도 결과가 같아 멱등 키(`Idempotency-Key`)가 없다. 다만 응답을 받지 못한 요청을 화면이 자동으로 다시 보내지는 않는다(§9).
  - 계정 상태는 기존 저장 여부보다 먼저 본다(§3). 첫 저장 뒤 정지되면 다시 저장은 `403 ACCESS_DENIED`이고 기존 행은 그대로 남는다.
- 삭제도 멱등이다. 저장하지 않은 항목을 지워도 `204`다.
- 저장·삭제의 응답에는 본문이 없다. 처음 저장과 다시 저장을 응답으로 구분하지 않는다.
- 한 항목만 묻는 조회는 없다. 화면은 목록으로 저장한 항목의 집합을 만든다(§9).
- 이 API는 REST 성숙도 2단계로 설계한다. 응답에 링크(HATEOAS)를 넣지 않는다.

## 2. 조회

### 2.1 요청

- 쿼리 파라미터가 없다. 보내도 읽지 않는다.
- 항목은 많아야 3개라 페이지를 나누지 않는다(00 §5 "크기가 정책으로 고정된 응답", 06 외부 계정 목록의 `items`와 같은 모양).

### 2.2 응답

```json
{
  "items": [
    { "verificationType": "BUSINESS_REGISTRATION", "wishedAt": "2026-12-12T14:31:38+09:00" },
    { "verificationType": "OFFICIAL_ACTIVITY", "wishedAt": "2026-12-12T14:32:05+09:00" }
  ]
}
```

| 필드 | 타입 | 설명 |
|---|---|---|
| `items` | 배열 | 저장한 희망 항목. 없으면 `[]`다. 많아야 3개다 |
| `items[].verificationType` | 문자열(enum) | §1의 세 값 중 하나 |
| `items[].wishedAt` | 문자열 | 처음 저장한 시각. `+09:00` 오프셋, 초 단위(00 §4) |

- 순서는 01 §4.3 표의 순서(`BUSINESS_REGISTRATION` → `PERFORMANCE_PARTICIPATION` → `OFFICIAL_ACTIVITY`)다. 저장 시각 순이 아니다.
- 응답은 처리 상태를 담지 않는다. 처리 절차가 없기 때문이다(ADR 3번). 확인된 항목인지는 Trust Profile(01)의 `verifications`가 알려 준다.
- 화면은 모르는 `verificationType` 값을 받아도 실패하지 않고 건너뛴다(00 §3: enum 값은 v1 안에서 추가될 수 있다).
- 조회는 한 SQL 문장이다. 저장·삭제와 겹치면 문장이 시작할 때의 값이 나온다.
- 응답은 캐시하지 않는다. `Cache-Control`에 `no-store`가 들어간다(Spring Security 기본 머리글, 18 §2와 같다).
- 목록은 객체(`items`)로 감싼다. 나중에 필드를 더해도 기존 화면이 깨지지 않는다(00 §3).

## 3. 저장

`PUT /api/v1/me/evidence-verification-wishes/{verificationType}`는 경로 값을 검사한 뒤(§5) 다음 순서로 판단한다.

1. 호출자 계정이 `ACTIVE` ARTIST가 아니면 `403 ACCESS_DENIED`다.
2. 이미 저장한 항목이면 아무것도 바꾸지 않고 `204`다.
3. 저장하고 `204`다. `wishedAt`은 서버 시계로 정한다.

- 증빙 확인 기록이 이미 있는 항목(Trust Profile `verifications`에 있는 항목)도 저장할 수 있다. 서버는 희망 항목과 증빙 확인 기록을 대조하지 않는다(ADR 4번).
- 정지된 아티스트는 새로 저장할 수 없다. 이미 저장한 행은 그대로 둔다(§6.3).
- 실명 본인확인(`IDENTITY`)을 요구하지 않는다(ADR 7번).
- 저장은 Trust Profile을 바꾸지 않는다. 저장한 뒤의 01 조회 응답은 저장 전과 같다(§7, §10).

## 4. 삭제

- `DELETE /api/v1/me/evidence-verification-wishes/{verificationType}`는 그 행을 지우고 `204`다. 행이 없어도 `204`다.
- 호출자 계정 상태를 보지 않는다. 정지된 ARTIST도 지울 수 있다. 정보주체가 자기 정보를 지우는 요구(개인정보보호법 §36)를 막지 않기 위해서다. 삭제는 정보를 줄이기만 하므로 정지된 계정에 허용해도 위험이 없다(18 §4와 같다).
- 전체 삭제나 여러 항목을 한 번에 지우는 요청은 없다. 항목이 많아야 3개라 하나씩 지우면 된다.
- 조회에서 숨는 행이 없다. 그래서 아티스트는 이 API로 자기 행을 모두 볼 수 있고 지울 수 있다.
- 로그인할 수 없는 아티스트가 처리방침의 개인정보 열람·삭제 요구 창구로 삭제를 요구하면, 운영자는 본인 확인 뒤 항목마다 한 문장으로 지운다(ADR "SQL 스케치"의 운영자 삭제). 한 문장이 한 행만 잠그므로 같은 계정의 탈퇴와 교착하지 않는다. 탈퇴하면 모두 지워진다(§6.3).

## 5. 응답 상태와 오류

오류 본문은 ADR-007의 `{code, message}`다. 새 `code`는 `INVALID_VERIFICATION_TYPE`(400)과 `EVIDENCE_VERIFICATION_WISH_BUSY`(503) 둘이다.

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| 시연 서버(`DEMO`)에서 허용 목록 밖 계정의 저장·삭제 | 403 | `DEMO_WRITE_NOT_ALLOWED` |
| EVENT_PARTNER가 부름(세 경로 모두) | 403 | `ACCESS_DENIED` |
| 저장에서 호출자 계정이 `ACTIVE`가 아님. `SUSPENDED`이거나, 인증을 통과한 뒤 저장 트랜잭션이 계정을 잠그고 다시 볼 때 탈퇴가 이미 커밋됨 | 403 | `ACCESS_DENIED` |
| 탈퇴(`WITHDRAWN`)가 커밋된 뒤 기존 토큰으로 새로 시작한 요청(세 경로 모두). NSU-167의 공통 인증 검사가 정한다([authentication/02](../adr/authentication/02_account_withdrawal.md) D3, 07 §6) | 401 | `AUTHENTICATION_REQUIRED` |
| 저장·삭제의 `verificationType`이 §1의 세 값이 아님(00 §8 "경로 값의 형식 오류") | 400 | `INVALID_VERIFICATION_TYPE` |
| 저장·삭제가 계정의 요청 한도를 넘음(아래). `Retry-After`를 붙인다 | 429 | `TOO_MANY_REQUESTS` |
| 저장·삭제에서 잠금 하나를 3초 안에 잡지 못했거나 교착으로 끊김. 같은 사용자의 탈퇴·상태 변경이나 운영자 작업이 끝나지 않았거나 DB가 느림. 아무것도 바뀌지 않는다. `Retry-After`는 붙이지 않는다 | 503 | `EVIDENCE_VERIFICATION_WISH_BUSY` |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |

검사 순서:

- 조회: `401` → `403 ACCESS_DENIED`(역할) → `200`
- 저장: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `429 TOO_MANY_REQUESTS` → `400 INVALID_VERIFICATION_TYPE` → `403 ACCESS_DENIED`(계정 상태) → `204`. 계정 상태 확인이나 저장에서 잠금 하나라도 3초 안에 잡지 못하면 `503 EVIDENCE_VERIFICATION_WISH_BUSY`다
- 삭제: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할) → `429 TOO_MANY_REQUESTS` → `400 INVALID_VERIFICATION_TYPE` → `204`. 삭제 문장이 행 잠금을 3초 안에 잡지 못하면 `503 EVIDENCE_VERIFICATION_WISH_BUSY`다

순서의 이유:

- 역할은 `SecurityConfig`의 URL 규칙이 컨트롤러 전에 막는다. 컨트롤러의 `@PreAuthorize`는 두 번째 방어선이다. 그래서 EVENT_PARTNER는 값이 틀려도 `403`이다.
- 경로 값은 문자열로 받아 컨트롤러에서 바꾼다. 그래서 값 검사(`400`)는 요청 한도(`429`) 뒤다(18의 `INVALID_ARTIST_ID`와 같은 자리). 값이 틀린 요청은 DB에 가지 않는다.
- 조회와 삭제는 계정 상태를 보지 않는다(§4). 본인 정보 조회가 계정 상태를 보지 않는 기존 규칙(01 §3, 09 §4.1의 본인 조회)과 같다. 정지된 ARTIST도 만료 전 토큰(최대 30분)으로 자기 목록을 볼 수 있다(09 §6, 18과 같은 받아들인 위험).
- 이 문서에서 "계정 상태를 보지 않는다"는 정지(`SUSPENDED`)를 말한다. 탈퇴가 커밋된 뒤 새로 시작한 요청은 세 경로 모두 인증 단계에서 `401`이다(authentication/02 D3, NSU-167이 구현). NSU-167 전에는 탈퇴한 호출자의 저장이 계정 상태 확인에서 `403`이다. 탈퇴와 겹쳐 인증을 이미 통과한 저장도 계정 상태 확인에서 `403`이다(§6.3 표).
- 시연 서버 검사(00 §8)는 인증 바로 다음이다. 전역 필터(NSU-158)가 `GET`·`HEAD`·`OPTIONS`가 아닌 요청을 거른다. 조회는 이 검사를 받지 않는다.
- 저장·삭제는 새 계정별 요청 한도 "증빙 확인 희망 항목"(`EVIDENCE_VERIFICATION_WISH`)을 함께 쓴다([ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) 표). 연달아 10건, 그 뒤 30초마다 1건이다(1시간 최대 130건). 숫자는 설정값이다.
  - `429`보다 앞의 거절(`401`, 시연 서버 `403`, 역할 `403`)은 한도를 쓰지 않는다.
  - `400 INVALID_VERIFICATION_TYPE`, 계정 상태 `403`, `503 EVIDENCE_VERIFICATION_WISH_BUSY`는 1회를 쓴다. `429`로 거절된 요청은 세지 않는다.
  - `Retry-After`는 1건을 다시 보낼 수 있을 때까지 남은 초다. Redis로 셀 때는 30 이하다.
  - Redis를 쓸 수 없으면 서버 메모리로 센다(`MEMORY_FALLBACK`). 그래서 이 한도 때문에 `503`이 나지는 않는다. 이때는 서버마다 연달아 `max(1, floor(10 ÷ N))`건, 간격 `30초 × N`이라(`N` = `user-request-limit.server-count`, user_request_limit/00 5번) `Retry-After`가 30을 넘을 수 있다. 화면은 상한을 가정하지 않고 응답 헤더의 초를 따른다.
  - 조회는 한도를 쓰지 않는다.
- `400`의 응답 메시지는 고정 문구("증빙 확인 항목 값이 올바르지 않습니다.")다. 받은 경로 값은 응답과 로그에 넣지 않는다(§7).

## 6. 저장과 동시성

### 6.1 표

`evidence_verification_wishes`(Flyway `V38`. ADR "저장"에 전체 SQL이 있다)

| 열 | 타입 | 규칙 |
|---|---|---|
| `artist_id` | `UUID` | `users(id)` 참조. `ON DELETE` 없음(`users` 행은 탈퇴해도 남는다) |
| `verification_type` | `VARCHAR(32)` | CHECK로 §1의 세 값만. V12 증빙 확인 기록의 값 제약과 같은 값이다 |
| `wished_at` | `TIMESTAMPTZ` | 앱 `Clock`으로 정한다. DB 기본값 없음 |

- 기본 키는 `(artist_id, verification_type)`이다. 같은 항목은 한 행이고, 아티스트당 많아야 3행이다.
- 인덱스는 기본 키 하나다. 조회, 삭제, 탈퇴 파기, FK 검사가 모두 `artist_id`로 시작하는 조건이다.
- 삽입 가드 트리거가 `ACTIVE` ARTIST에게만 행을 넣는다. `users` 행을 `FOR SHARE`로 잠그고 본다. 운영자 SQL도 막는다(`23514`).
- 키 고정 트리거가 `artist_id`나 `verification_type`을 바꾸는 UPDATE를 거절한다(`23514`). 가드는 INSERT에만 있으므로, 행을 다른 사용자에게 옮기거나 정지된 계정의 행을 다른 항목으로 바꿔 가드를 피하는 길을 막는다. 새 (아티스트, 항목) 조합은 INSERT로만 생긴다.
- 트리거 함수는 `search_path`를 고정하고 표를 트리거가 걸린 표의 스키마(`TG_TABLE_SCHEMA`)로 한정한다(V29·V31과 같다).

### 6.2 저장·삭제 트랜잭션

저장은 한 트랜잭션(`READ COMMITTED`)에서 다음 순서로 한다.

1. 호출자 `users` 행을 `FOR SHARE`로 잠그고 `ACTIVE` ARTIST인지 본다.
2. `INSERT … ON CONFLICT (artist_id, verification_type) DO NOTHING`으로 넣는다. 삽입 가드가 같은 행을 다시 `FOR SHARE`로 본다.

- 같은 항목의 저장이 겹치면 뒤의 INSERT가 앞의 커밋을 기다린 뒤 아무것도 하지 않는다. 둘 다 `204`이고 행은 하나다.
- 저장 트랜잭션은 격리 수준을 DB 기본값에 맡기지 않고 `READ COMMITTED`를 지정한다. DB 기본값이 `REPEATABLE READ`면 기다린 INSERT가 자기 스냅숏 뒤에 커밋된 행과 부딪혀 `40001`로 끝날 수 있고(ADR "확인한 버전"), 그러면 `500`이다.
- 삭제는 `DELETE … WHERE artist_id = ? AND verification_type = ?` 한 문장이다.
  - 삭제 트랜잭션도 `READ COMMITTED`를 지정한다. DB 기본값이 `REPEATABLE READ`면 같은 행을 먼저 지운 삭제나 탈퇴가 커밋된 뒤 기다리던 `DELETE`가 `40001`로 실패해 `500`이 된다. `READ COMMITTED`에서는 이미 지워진 행을 건너뛰고 `204`다(18 §6.2와 같다).
- 저장·삭제 트랜잭션은 잠금 하나를 3초까지만 기다린다(`SET LOCAL lock_timeout = '3s'`, 18 §6.2와 같은 방식).
  - 상한은 잠금 획득 시도마다 따로 걸린다. 요청 전체의 대기 시간에는 상한을 두지 않는다.
  - 한 잠금이라도 3초를 넘거나 교착(`40P01`)으로 끊기면 `503 EVIDENCE_VERIFICATION_WISH_BUSY`이고 아무것도 바뀌지 않는다.

### 6.3 정지와 탈퇴

- 정지(`SUSPENDED`)는 행을 지우지 않는다(SSOT `AUTH-162`: `SUSPENDED`는 파기하지 않는다). 정지된 아티스트는 새로 저장할 수 없고(§3), 조회와 삭제는 할 수 있다(§4).
- 탈퇴하면 그 아티스트의 행을 즉시 지운다.
- 지우는 장치는 계정 상태 트리거다. `users.status`가 `WITHDRAWN`으로 바뀌는 UPDATE의 같은 트랜잭션에서 트리거(`AFTER UPDATE OF status`, V38)가 지운다.
  - 조건은 V29·V31과 같다: `NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN'`.
  - 탈퇴 기능은 NSU-167이 만든다. 탈퇴 절차(`withdraw_account()`)가 상태를 바꾸면 이 트리거가 지운다.
  - 상태 트리거가 돌지 않은 채 `WITHDRAWN`이 된 계정(트리거를 끄고 바꾼 상태, 백업 복원)의 남은 행은 `withdraw_account()`를 다시 부르면 지운다(ADR 9번 "남은 행 정리").
- 탈퇴 트랜잭션이 `READ COMMITTED`가 아니면 트리거가 예외를 던져 탈퇴를 롤백한다. `REPEATABLE READ` 스냅숏은 탈퇴 직전에 커밋된 저장을 보지 못해 행이 남을 수 있기 때문이다.
- 트리거는 지울 행을 미리 잠그지 않는다. 행마다 주인이 한 명이라, 서로 다른 아티스트의 탈퇴는 같은 행을 지우지 않는다(ADR 9번).

| 동시에 일어난 일 | 결과 |
|---|---|
| 같은 항목의 저장 두 개 | 둘 다 `204`이고 행은 하나다. `wishedAt`은 행을 만든 요청의 시각이고, 다른 요청은 바꾸지 않는다 |
| 다른 항목의 저장 두 개 | 둘 다 `204`이고 행이 둘이다. `users` 행 잠금이 공유 잠금이라 서로 기다리지 않는다 |
| 같은 항목의 저장과 삭제 | 보장하는 것은 하나다. 저장 성공 응답을 받은 뒤 보낸 삭제는 그 행을 지운다. 두 요청이 겹치면 삭제가 `204`를 받아도 저장이 남을 수 있다. 저장의 INSERT가 커밋되기 전에 시작한 `DELETE` 문장은 그 행을 보지 못하기 때문이다(18 §6.3과 같다). 화면은 요청을 하나씩 차례로 보낸다(§9) |
| 저장과 탈퇴 | 탈퇴가 먼저 `users` 행을 잡으면 저장은 탈퇴의 커밋을 기다린 뒤 `403 ACCESS_DENIED`이고 행이 생기지 않는다. 저장이 먼저 잡으면 탈퇴가 저장의 커밋을 기다린 뒤 트리거가 그 행을 지운다 |
| 저장과 정지 | 정지가 먼저면 저장은 기다린 뒤 `403 ACCESS_DENIED`다. 저장이 먼저면 정지가 저장의 커밋을 기다리고, 행은 남는다 |
| 삭제와 탈퇴 | 먼저 행을 잠근 쪽이 지운다. 다른 쪽은 그 커밋을 기다린 뒤 이미 지워진 행을 건너뛴다. 삭제는 `users` 행을 잠그지 않으므로 교착하지 않는다 |
| 조회 중 저장·삭제·탈퇴 | 조회는 한 문장이 시작할 때의 값이다. 바뀐 것은 다음 조회에 나온다 |

## 7. 로그와 개인정보

- 희망 항목은 그 아티스트만 본다. 다른 회원과 행사 관계자에게 내보내는 API·알림·통계를 만들지 않는다. 운영자가 희망 항목을 보는 방법은 NSU-145 다음 단계가 정한다.
- 희망 항목은 Trust Profile(01)의 `verifications`에 들어가지 않고 확인 배지를 켜지 않는다. 추천 순위와 Eligibility에도 쓰지 않는다. 장치는 ADR 10번에, 시험은 §10 "Trust Profile·배지와 분리"에 있다.
- 누가 어떤 항목을 희망했는지는 앱 로그에 남지 않는다.
  - 요청 완료 줄은 원본 주소가 아니라 경로 패턴(`/api/v1/me/evidence-verification-wishes/{verificationType}`)을 남긴다([ADR logging/00](../adr/logging/00_structured_logs_and_request_id.md) Decision 5).
  - 이 모듈의 로그 문장은 잠금 대기 초과·교착 WARN 하나다. 사용자 식별자와 항목 값 없이 SQLSTATE만 남긴다.
  - 받지 않는 값의 `400`도 받은 값을 로그와 응답에 넣지 않는다. 경로 값은 사용자 입력이기 때문이다.
  - 배포 nginx 접근 로그는 메서드, 실제 경로, 상태를 남긴다(`nsu_access`). 그래서 어떤 항목에 저장·삭제 요청이 있었는지는 nginx 줄에 남는다. 이것은 요청 줄의 경로를 남기기로 한 [logging/00](../adr/logging/00_structured_logs_and_request_id.md) Decision 7의 경계(사람 결정)를 따른 것이다. nginx 줄에는 계정 식별자가 없고, 같은 요청 ID로 이어지는 이 흐름의 앱 로그 줄에도 없다. 그래서 "누가" 희망했는지는 로그로 이어지지 않는다(18 §7과 같다). 접근 로그의 경로 가림 여부와 보관 기간은 실사용자 공개 전에 NSU-244가 정한다.
- 새로 모으는 개인정보(아티스트, 희망 항목, 저장 시각)는 처리방침에 적는다(NSU-165, ADR "넘기는 것"). 아티스트가 지우거나 탈퇴하면 바로 지운다.
- 서류, 사업자등록번호, 메모는 받지 않는다(`SEC-120`, ADR 13번 "서류를 받기 전에 갖출 것").

## 8. 예시

조회:

```http
GET /api/v1/me/evidence-verification-wishes
Authorization: Bearer {accessToken}
```

```json
{
  "items": [
    { "verificationType": "BUSINESS_REGISTRATION", "wishedAt": "2026-12-12T14:31:38+09:00" },
    { "verificationType": "OFFICIAL_ACTIVITY", "wishedAt": "2026-12-12T14:32:05+09:00" }
  ]
}
```

저장한 항목이 없으면:

```json
{ "items": [] }
```

저장과 삭제:

```http
PUT /api/v1/me/evidence-verification-wishes/PERFORMANCE_PARTICIPATION
Authorization: Bearer {accessToken}

HTTP/1.1 204 No Content
```

```http
DELETE /api/v1/me/evidence-verification-wishes/BUSINESS_REGISTRATION
Authorization: Bearer {accessToken}

HTTP/1.1 204 No Content
```

받지 않는 값(`COPYRIGHT`, 소문자, 모르는 값):

```json
{ "code": "INVALID_VERIFICATION_TYPE", "message": "증빙 확인 항목 값이 올바르지 않습니다." }
```

정지된 아티스트의 저장, EVENT_PARTNER의 호출:

```json
{ "code": "ACCESS_DENIED", "message": "접근 권한이 없습니다." }
```

잠금 대기 초과:

```json
{ "code": "EVIDENCE_VERIFICATION_WISH_BUSY", "message": "다른 변경을 처리하고 있습니다. 잠시 후 다시 시도해 주세요." }
```

## 9. 화면이 바꿀 것

- 아티스트의 "추가 검증 희망 항목" 칸(`profile-tab.jsx`)을 이 API로 옮긴다. 행사 관계자의 칸은 지금처럼 브라우저에 둔다(`TRUST-142`).
- 칸 바꾸기:
  - "공식 발매·실연 참여·공연 활동" 한 칸을 "실연 참여"(`PERFORMANCE_PARTICIPATION`)와 "공식 발매·공연 활동"(`OFFICIAL_ACTIVITY`) 두 칸으로 나눈다.
  - "작업물 이용 권리" 칸은 빼고 "작업물 이용 권리는 곡을 올릴 때 확인합니다." 안내로 바꾼다(`ADMIN-095` v1.17).
  - 칸 제목, 설명, 저장한 뒤의 안내는 ADR 13번의 문구를 쓴다. 확정은 프론트 담당이 한다.
  - 희망 항목에 "확인됨", "검토 중", "접수됨", "신청 완료"를 쓰지 않는다. 처리를 약속하는 문장(예: "곧 확인해 드립니다")도 쓰지 않는다.
- 서버 모드(`AUTH_API_MODE === 'server'`)에서만 이 API를 부르고 아래 브라우저 값을 정리한다. 토큰 없는 체험 모드(기본 `demo`)는 지금처럼 브라우저에 저장한다(`use-external-accounts.js`와 같은 방식, 설계 리뷰 지적).
- 브라우저 값은 서버로 옮기지 않는다. 브라우저 프로필 값(아티스트 칸 `business`·`rights`·`performance`과 상태 문구 `verification`)은 계정에 묶여 있지 않고, 한 칸이 두 항목으로 나뉘어 옮길 값을 정할 수 없다. 서버 모드에서 연결한 뒤 아티스트 칸의 브라우저 값은 지운다.
- 들어올 때 `GET`으로 저장한 항목의 집합을 만들고 체크 상태를 맞춘다.
- 저장 버튼은 바뀐 항목만 하나씩 차례로 보낸다. 체크한 항목은 `PUT`, 해제한 항목은 `DELETE`다. 앞 요청의 응답을 받은 뒤 다음 요청을 보낸다(§6.3 표).
- 다 보낸 뒤와 중간에 하나라도 실패했을 때는 `GET`으로 다시 읽어 체크 상태를 서버 값에 맞춘다. 저장 버튼 하나가 요청 여러 개라 일부만 바뀔 수 있기 때문이다.
- 응답을 받지 못한 요청(시간 초과, 연결 끊김)은 서버에 반영됐을 수도 있다. 화면은 그 요청을 자동으로 다시 보내지 않는다. 남은 요청도 멈추고 `GET`으로 다시 읽어 서버 값을 보여 준 뒤, 바꾸려면 사용자가 다시 고르게 한다. 다른 기기가 그 사이에 같은 항목을 지웠으면, 늦게 다시 보낸 `PUT`이 그 삭제를 되돌리기 때문이다.
- 오류:
  - `403 DEMO_WRITE_NOT_ALLOWED`: 시연 서버 안내(00 §8)를 보여 준다.
  - `403 ACCESS_DENIED`(저장): 지금은 저장할 수 없다고 알린다. 체크 해제(삭제)는 된다.
  - `429 TOO_MANY_REQUESTS`: `Retry-After`초 뒤에 다시 할 수 있다고 알린다.
  - `503 EVIDENCE_VERIFICATION_WISH_BUSY`: 잠시 뒤 다시 시도하게 한다.
  - `400 INVALID_VERIFICATION_TYPE`: 화면이 보낸 값이 세 값과 다르다는 뜻이다. 다시 읽어 맞춘다.
- 배지와 섞지 않는다. 희망 항목을 확인 배지 계산(`verification-badge.js`의 `describeVerifications`, `badgeView`)에 넣지 않는다. 희망 항목이 있어도 배지 색과 확인 항목 목록이 바뀌지 않는 시험을 `verification-badge.test.js`에 더한다.
- 확인된 항목 표시(선택): 본인 Trust Profile(01)의 `verifications`에 그 항목이 있으면 칸 옆에 "확인됨"을 보일 수 있다. 저장한 희망이 없는 칸은 체크를 막아도 되지만, 이미 저장한 희망은 언제나 해제(`DELETE`)할 수 있어야 한다. 희망을 지워도 Trust Profile의 확인 기록은 그대로다. 이 "확인됨"은 Trust Profile에서 온 값이다. 희망 항목을 저장했다는 이유로 쓰지 않는다. 이미 저장한 희망은 서버에 남아도 해가 없다(ADR 4번).
- 처리방침 문구: 가입 화면 처리방침(`signup-terms.js`)의 처리 항목 표에 증빙 확인 희망 항목 행을 더한다. 문안은 ADR "넘기는 것"(NSU-165)에 있다. 이 연결과 함께 바꾼다. 약관 글자가 바뀌면 `privacy` 버전이 오르므로 서버의 `SIGNUP_REQUIRED_TERMS`와 같은 배포로 낸다(runbook demo_deployment S4).

## 10. 테스트 기준

DB가 관여하는 경우(동시 요청, 트리거, 격리 수준, 잠금 대기)는 실제 PostgreSQL(Testcontainers)로 확인한다.

**조회 API**

| 대상 | 경우 |
|---|---|
| 역할 | 토큰이 없으면 `401`. EVENT_PARTNER는 `403 ACCESS_DENIED` |
| 빈 목록 | 저장이 없으면 `200`, `items: []` |
| 순서와 형식 | 세 항목을 `OFFICIAL_ACTIVITY`, `BUSINESS_REGISTRATION`, `PERFORMANCE_PARTICIPATION` 순서로 다른 시각(앱 `Clock`)에 저장하면, 응답은 `BUSINESS_REGISTRATION`, `PERFORMANCE_PARTICIPATION`, `OFFICIAL_ACTIVITY` 순서다. `wishedAt`은 저장 때의 `Clock` 시각을 `+09:00`, 초 단위로 나타낸다 |
| 본인만 | 두 아티스트가 각자 저장하면 서로의 목록에 상대의 항목이 나오지 않는다 |
| 계정 상태 | 정지된 ARTIST의 유효한 토큰으로 한 조회는 `200`이고 저장한 항목이 나온다 |
| 캐시 | 응답의 `Cache-Control`에 `no-store`가 있다 |
| 쿼리 | `?verificationType=OFFICIAL_ACTIVITY&page=1`을 붙인 조회의 응답이 붙이지 않은 조회와 같다 |

**저장 API**

| 대상 | 경우 |
|---|---|
| 역할 | 토큰이 없으면 `401`. EVENT_PARTNER는 `403 ACCESS_DENIED`이고 행이 생기지 않는다. 값이 틀려도 `403`이다 |
| 첫 저장 | `204`이고 목록에 나온다. `wishedAt`은 앱 `Clock`의 시각이다 |
| 멱등 | 같은 항목을 나중 시각에 다시 저장하면 둘 다 `204`, 행은 하나, `wishedAt`은 첫 시각이다 |
| 받지 않는 값 | `IDENTITY`, `EXTERNAL_ACCOUNT`, `COPYRIGHT`, `business_registration`, `business-registration`, `RIGHTS`, 모르는 값은 `400 INVALID_VERIFICATION_TYPE`이고 행이 생기지 않는다. 응답 메시지에 받은 값이 없다 |
| 계정 상태 | `SUSPENDED` ARTIST의 유효한 토큰으로 한 저장은 `403 ACCESS_DENIED`이고 행이 생기지 않는다. 정지 전에 저장한 행은 그대로다 |
| 확인된 항목 | 증빙 확인 기록이 있는 항목도 `204`로 저장되고 목록에 나온다 |
| 본문 | 경로가 `OFFICIAL_ACTIVITY`이고 본문이 `{"verificationType":"BUSINESS_REGISTRATION"}`(JSON)인 저장은 `204`이고 `OFFICIAL_ACTIVITY` 행만 생긴다. 같은 본문을 붙인 삭제도 경로의 항목만 지운다 |
| 동시 저장(같은 항목) | 같은 항목의 저장 두 개를 배리어로 같은 순간에 출발시키고 20번 되풀이한다(매번 행을 되돌린다). 매번 둘 다 `204`이고 행은 하나다 |
| 저장의 격리 수준 | DB 기본 격리 수준을 `REPEATABLE READ`로 바꾼 뒤, 다른 연결이 같은 아티스트·항목의 행을 SQL로 INSERT하고 커밋을 보류한다. API 저장을 보내고 그 연결이 잠금을 기다리는 것(`pg_stat_activity`의 `wait_event_type = 'Lock'`)을 확인한 다음 커밋한다. 저장은 `204`이고 행은 하나다. 동시에 출발시키는 시험만으로는 DB에서 차례로 돌아 잘못된 격리 수준도 통과할 수 있어서 둔다 |
| 동시 저장(다른 항목) | 다른 연결이 같은 아티스트의 `BUSINESS_REGISTRATION` 행을 SQL로 INSERT하고 커밋을 보류한 동안, `OFFICIAL_ACTIVITY` 저장은 그 커밋을 기다리지 않고 `204`다 |
| 요청 한도 | 기본 설정에서 Redis로 셀 때, 저장·삭제를 섞은 11번째는 `429`이고 `Retry-After`는 남은 초(30 이하)다. Redis를 쓸 수 없고 `server-count`가 2면 6번째가 `429`이고 `Retry-After`가 30을 넘는다(메모리 카운터). EVENT_PARTNER의 요청(`403`)은 한도를 쓰지 않고, `400`과 계정 상태 `403`은 1회를 쓴다. 조회는 한도를 쓰지 않는다 |
| 시연 서버 | 시연 프로필에서 허용 목록 밖 ARTIST의 저장·삭제는 `403 DEMO_WRITE_NOT_ALLOWED`이고 행이 바뀌지 않는다. 조회는 `200`이다 |
| 잠금 대기 | 다른 연결이 호출자 `users` 행을 `FOR NO KEY UPDATE`로 쥐고 있으면 저장은 약 3초 뒤 `503 EVIDENCE_VERIFICATION_WISH_BUSY`이고 행이 없다. WARN 한 줄이 남고, 그 줄에 식별자와 항목 값이 없다 |

**삭제 API**

| 대상 | 경우 |
|---|---|
| 역할 | 토큰이 없으면 `401`. EVENT_PARTNER는 `403 ACCESS_DENIED` |
| 삭제 | 저장한 뒤 삭제하면 `204`이고 목록에서 빠진다. 저장하지 않은 항목을 삭제해도 `204`다 |
| 받지 않는 값 | 저장과 같은 값은 `400 INVALID_VERIFICATION_TYPE`이고 행이 바뀌지 않는다 |
| 계정 상태 | `SUSPENDED` ARTIST의 삭제는 `204`이고 행이 지워진다 |
| 본인만 | 한 아티스트의 삭제가 다른 아티스트의 같은 항목을 지우지 않는다 |
| 겹친 삭제 | DB 기본 격리 수준을 `REPEATABLE READ`로 바꾼 뒤, 다른 트랜잭션이 같은 행을 지우고 커밋하기 전에 삭제를 보내 행 잠금을 기다리게 한다. 그 트랜잭션이 커밋하면 삭제는 `204`이고 행이 없다 |
| 잠금 대기 | 다른 연결이 그 행을 `FOR UPDATE`로 쥐고 있으면 삭제는 약 3초 뒤 `503 EVIDENCE_VERIFICATION_WISH_BUSY`이고 행이 그대로다 |

**저장과 DB**

| 대상 | 경우 |
|---|---|
| 기본 키 | 같은 아티스트·항목을 SQL로 두 번 INSERT하면 두 번째는 `23505`다 |
| 값 제약 | SQL INSERT의 `verification_type`이 세 값이 아니면(`COPYRIGHT` 등) `23514`다 |
| 삽입 가드 | SQL INSERT에서 아티스트 쪽이 `SUSPENDED`·`WITHDRAWN`이거나 EVENT_PARTNER면 `23514`이고 행이 없다. `ACTIVE` ARTIST면 들어간다. 같은 이름의 임시 표(`CREATE TEMP TABLE users`)에 그 사용자를 `ACTIVE` ARTIST로 넣고 `search_path`를 바꾼 연결에서도 거절된다 |
| 키 고정 | 행의 `artist_id`를 다른 `ACTIVE` ARTIST로 바꾸는 UPDATE와, `SUSPENDED` 아티스트의 기존 행에서 `verification_type`만 다른 허용 값으로 바꾸는 UPDATE는 `23514`이고 행이 그대로다. `wished_at`만 바꾸거나 `SET`에 같은 키 값을 넣은 UPDATE는 성공한다 |
| 탈퇴 파기 | 아티스트의 `status`를 `WITHDRAWN`으로 바꾸고 커밋하면 그 아티스트의 행이 모두 없다. 롤백하면 남는다. `SUSPENDED`로 바꾸면 남는다. 다른 아티스트의 행은 그대로다. 이미 `WITHDRAWN`인 사용자를 다시 `WITHDRAWN`으로 바꾸는 `READ COMMITTED` UPDATE는 성공하고 행 변화가 없다. V38 트리거 정의(`pg_get_triggerdef`)에 `OLD.status IS DISTINCT FROM 'WITHDRAWN'` 조건이 있다. 같은 이름의 임시 표(`CREATE TEMP TABLE evidence_verification_wishes`)를 만들고 `search_path`를 바꾼 연결에서 탈퇴해도 실제 표의 행이 지워지고 임시 표는 그대로다 |
| 격리 수준 | `REPEATABLE READ` 트랜잭션에서 `ACTIVE` 아티스트를 `WITHDRAWN`으로 바꾸면 예외이고 상태와 행이 그대로다. 같은 사건의 트리거는 이름 순서로 돌고 V38 트리거 이름이 `users`의 `AFTER UPDATE OF status` 트리거 가운데 가장 앞이라, 예외 메시지가 이 표의 파기를 가리킨다. 다른 표의 같은 시험(V25·V29·V31)은 V38 트리거를 끄고 자기 트리거의 메시지를 본다(ADR "저장"의 V38 주석) |
| 저장과 탈퇴 겹침 | 두 DB 연결로 본다. (1) 탈퇴 UPDATE의 커밋을 보류한 채 저장을 다른 스레드에서 시작하면 기다린다. 탈퇴를 커밋하면 저장은 `403 ACCESS_DENIED`이고 행이 없다. (2) 저장이 `users` 행을 잡은 뒤 커밋을 보류한 채 탈퇴 UPDATE를 시작하면 기다린다. 저장을 커밋하면 탈퇴가 끝나고 행이 없다. 어느 경우도 교착(`40P01`)이 없다 |
| 저장과 정지 겹침 | 저장과 탈퇴 겹침과 같은 두 경우를 정지(`SUSPENDED`)로 본다. (1) 정지를 커밋하면 기다리던 저장은 `403 ACCESS_DENIED`이고 행이 없다. (2) 저장을 커밋하면 기다리던 정지가 끝나고 행은 남는다. 어느 경우도 교착이 없다 |
| 삭제와 탈퇴 겹침 | 행이 셋인 아티스트에 대해 삭제 한 건과 그 계정의 탈퇴 UPDATE를 배리어로 같은 순간에 출발시키고 20번 되풀이한다. 교착 없이 둘 다 끝나고(삭제는 `204`. 탈퇴가 먼저 커밋된 뒤 인증을 시작한 삭제는 `401`, §4) 행이 없다 |
| 운영자 SQL과 탈퇴 겹침 | (1) 탈퇴 UPDATE의 커밋을 보류한 채 다른 연결에서 SQL INSERT하면 기다리고, 탈퇴를 커밋하면 `23514`이고 행이 없다. (2) SQL INSERT의 커밋을 보류한 채 탈퇴를 시작하면 기다리고, INSERT를 커밋하면 탈퇴가 끝나고 행이 없다 |
| 남은 행 정리 | 병합 기준에 #428이 있으면 확인한다. 이 표의 트리거를 끈 채 아티스트의 상태를 `WITHDRAWN`으로 바꾸면 행이 남는다. `withdraw_account()`를 부르면 `ALREADY_WITHDRAWN`이고 행이 없다 |
| 인덱스 | `enable_seqscan = off`에서 조회·삭제 SQL과 트리거의 삭제 문장과 같은 SQL의 `EXPLAIN`에 `Seq Scan`이 없다 |

**Trust Profile·배지와 분리**

| 대상 | 경우 |
|---|---|
| Trust Profile 응답 | 세 항목을 저장하기 전과 뒤에 그 아티스트의 Trust Profile(`GET /api/v1/artists/{artistId}/trust-profile`) 응답 본문이 같다(앱 `Clock` 고정). EVENT_PARTNER가 부른 응답과 본인이 부른 응답 모두 같고, `verifications`에 세 항목이 없다 |
| 기록과 함께 | 증빙 확인 기록으로 `PERFORMANCE_PARTICIPATION` 하나를 남기고 세 항목을 희망하면, `verifications`에는 그 기록 하나만 있다 |
| source | 애플리케이션 컨텍스트의 `VerificationSource` 빈 가운데 `verification.evidence.wish` 패키지의 클래스가 없다. 세 항목을 저장한 아티스트에 대해 `CompositeVerificationReader`가 돌려주는 항목이 저장 전과 같다 |
| 스캔 | `EvidenceVerificationDisplayOnlyScanTest`에 더한다. (1) 모듈에서 `wish` 밖의 파일은 `evidence_verification_wishes`와 `verification.evidence.wish`를 쓰지 않는다. (2) `wish` 패키지의 파일은 `evidence_verifications`와 `evidence_verification_audit_events`를 쓰지 않는다. (3) 모듈에서 `wish` 밖의 파일에는 SQL 쓰기 문장(`INSERT INTO`, `UPDATE … SET`, `DELETE FROM`, `MERGE INTO` 형태, 대소문자 무관)이 없다. 단어만 맞추면 SQL 없는 `delete(...)` 선언과 주석에도 맞으므로, 패턴이 SQL 없는 선언·주석에는 맞지 않고 실제 SQL 문장에는 맞는지 따로 시험한다. (4) 모듈 밖 금지 규칙의 마이그레이션 예외는 V12와, 이름이 `__create_evidence_verification_wishes.sql`로 끝나는 파일 하나다(번호가 바뀌어도 맞는다). #428이 먼저 머지됐으면 그 `V35__account_withdrawal.sql`도 남는다 |
| 값 집합 | 앱이 받는 값, V38 CHECK, V12 CHECK의 값 집합이 같다. CHECK는 `pg_get_constraintdef`로 읽는다 |

**문서와 관측**

| 대상 | 경우 |
|---|---|
| OpenAPI | 세 operation이 태그 `증빙 확인 희망 항목`으로 나온다. 저장·삭제의 경로 변수 `verificationType`은 문자열이고 허용 값이 세 값이다. 응답의 `items[].verificationType`도 세 값이다. 에러 표의 상태마다 `@ApiResponse`(`ErrorResponse`)가 있고, 저장·삭제에는 `429`(`Retry-After`)가 자동으로 나온다 |
| 요청 한도 범위 | `UserRequestLimitCoverageIntegrationTest`가 저장·삭제 핸들러의 `@UserRequestLimit(EVIDENCE_VERIFICATION_WISH)`를 확인한다 |
| 운영 관측 | 저장·조회·삭제, 받지 않는 값의 `400`, 잠금 대기 초과 흐름에서 배포 설정 인코더의 실제 출력 바이트에 아티스트 ID와 항목 값이 없다(`LogPrivacyIntegrationTest`와 같은 방식). 잠금 대기 초과 WARN은 남는다(양성 대조) |

## 11. 함께 바뀌는 문서

| 문서·파일 | 바꿀 내용 |
|---|---|
| `docs/api/00_conventions.md` §10.1 | 태그 목록에 `증빙 확인 희망 항목`을 더한다(머지 직전, 줄 추가만) |
| [01 Trust Profile](./01_trust_profile.md) §4.3 | 희망 항목은 `verifications`에 넣지 않는다는 한 줄과 링크(이 PR) |
| [ADR artist_trust_architecture/10](../adr/artist_trust_architecture/10_evidence_verification_records.md) | 9번 스캔의 마이그레이션 예외, 하위 패키지 `wish`의 규칙, NSU-145 진행 한 줄(이 PR) |
| [ADR user_request_limit/00](../adr/user_request_limit/00_per_account_request_limits.md) | Decision 표에 `EVIDENCE_VERIFICATION_WISH` 행, 5번에 근거 한 줄(이 PR) |
| `ErrorCode` | `INVALID_VERIFICATION_TYPE`, `EVIDENCE_VERIFICATION_WISH_BUSY`(다른 사람 파일, PR 특이사항) |
| `SecurityConfig` | `/api/v1/me/evidence-verification-wishes`와 그 아래를 ARTIST로(다른 사람 파일, PR 특이사항) |
| [ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D4, 탈퇴 runbook, 탈퇴 절차 시험 | 이 PR은 고치지 않는다. NSU-167에 행 추가를 요청한다. `withdraw_account()`의 이미 탈퇴 분기와 탈퇴 절차 시험은 늦게 머지하는 쪽이 더한다(ADR 9번, "넘기는 것") |
| SSOT | `TRUST-142` 아래 문장과 `AUTH-162` 5항의 파기 대상(minor 리비전). 지휘 세션이 올린다 |
| 용어집 | "증빙 확인 희망 항목" 항목 |
| 처리방침(NSU-165), `signup-terms.js`(프론트), [demo_environment/00](../adr/demo_environment/00_demo_signup_screen_and_notices.md)(강석윤 님) | 처리 항목 표에 증빙 확인 희망 항목 행 추가 |
