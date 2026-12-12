# ADR: 증빙 확인 희망 항목 — 아티스트가 운영자 확인을 받고 싶은 항목의 저장 (NSU-145 1단계)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-12** (김동엽, NSU-145 설계 세션 design-nsu-145). 1번(범위)은 지휘 세션이 정하고 사용자에게 알렸다. 9번(탈퇴 파기를 이 표의 트리거로)은 지휘 세션의 설계 지시("V31 방식")를 따랐다. Linear priority가 Medium이라 설계 후보 경쟁(architect)은 하지 않았다(engineering-router 2.2절). 나머지는 근거 문서와 2026-11-16 사용자 기준("사용자 경험 우선, 차이가 없으면 권장안")에 따라 설계 세션이 정했다
- 결정 ID: D47
- 요구사항: SSOT `TRUST-142`(선택 Trust Verification 후보. EVENT_PARTNER 검증 요소는 별도 정책 확정 전까지 추가하지 않는다), `TRUST-142`·`ADMIN-095` v1.24 초안(팀 확인 전. 세 항목은 운영자의 증빙 확인 기록으로 표시하고, 증빙 접수 창구, 서류 보관, 제출을 받아 반려하는 절차는 NSU-145가 정한다), `TRUST-143`·`TRUST-153`(Trust Signal과 추천 순위 분리), `TRUST-152`(Verification은 Reliability에 더하지 않음), `ADMIN-095` v1.17(관리자 권리 검증 없음), `ADMIN-096`·`SEC-118` v1.28(서류 원본을 열기 전 바이러스 검사), `AUTH-162`(탈퇴 때 DB 개인정보 즉시 파기, `SUSPENDED`는 파기하지 않음), `SEC-120`(개인정보 최소화), `LEGAL-137`(법률 검토). 이 ADR이 더하는 요구사항 문구는 SSOT 초안으로 올린다(아래 "SSOT 반영")
- 관련
  - 이슈: [NSU-145](https://linear.app/nsu-capstone/issue/NSU-145)(GitHub #212)의 1단계. 이슈는 닫지 않는다. 뒤에 붙는 이슈: NSU-167(회원 탈퇴, 강석윤 님, PR #428), NSU-165(개인정보처리방침), NSU-80(관리자 화면), NSU-110(확인 배지)
  - 계약: [21 증빙 확인 희망 항목 API](../../api/21_evidence_verification_wishes.md)(새 문서), [01 Trust Profile](../../api/01_trust_profile.md) §3·§4.3·§7, [18 관심 아티스트](../../api/18_saved_artists.md)(본보기), [00 공통 규칙](../../api/00_conventions.md) §2·§3·§4·§5·§8·§10.1·§12
  - ADR: [10 증빙 확인 기록](./10_evidence_verification_records.md)(D46, 이 ADR이 그 위에 더한다), [external_links/00](../external_links/00_external_account_links.md) 5-2번(배지 기준), [saved_artists/00](../saved_artists/00_saved_artists_api.md)(삽입 가드·탈퇴 트리거 본보기), [authentication/02](../authentication/02_account_withdrawal.md) D4, [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md)(새 한도), [logging/00](../logging/00_structured_logs_and_request_id.md) Decision 5·7, [identity_verification/00](../identity_verification/00_mvp_sandbox_identity_verification.md)(시연 서버 공개 쓰기)
- 확인한 버전: Spring Boot 4.1.1, Java 25, PostgreSQL 18. `REPEATABLE READ`에서 `INSERT … ON CONFLICT DO NOTHING`이 자기 스냅숏 뒤에 커밋된 행과 부딪히면 직렬화 오류(`40001`)로 끝나는 동작은 PostgreSQL 문서(Context7)에서 찾지 못했다. 실행기 소스(`ExecCheckTupleVisible`)로 판단했고, 계약 21 §10의 "DB 기본 격리 수준 `REPEATABLE READ`" 시험으로 확인한다
- 확인한 버전(Spring): Spring Framework 6.0부터 class 기반 프록시는 package-private 메서드의 `@Transactional`도 적용한다(Context7, Spring Framework 참조 문서 "Method visibility and @Transactional in proxy mode"). 프록시를 거친 외부 호출에만 적용되므로 컨트롤러가 서비스 메서드를 부르는 구조를 지킨다. 계약 21 §10의 동시 저장(같은 항목)과 겹친 삭제 시험(둘 다 DB 기본 격리 수준을 `REPEATABLE READ`로 바꾼 뒤 본다)이 실제 적용을 확인한다

---

## Decision

아티스트는 마이페이지에서 운영자의 증빙 확인을 받고 싶은 항목을 **증빙 확인 희망 항목**으로 저장하고, 다시 보고, 지울 수 있다. 받는 항목은 사업자등록(`BUSINESS_REGISTRATION`), 실연 참여(`PERFORMANCE_PARTICIPATION`), 공식 발매·공연 활동(`OFFICIAL_ACTIVITY`) 셋이다. 희망 항목은 아티스트의 의사 표시다. 접수도 Verification도 아니며, Trust Profile과 확인 배지를 바꾸지 않는다. 서류를 받고 운영자가 확인하는 절차는 아직 없다. 그 절차는 NSU-145의 다음 단계가 이 표와 [10](./10_evidence_verification_records.md)의 증빙 확인 기록 위에 정한다.

| # | 정한 것 | 결정 | 정한 사람 |
|---|---|---|---|
| 1 | 범위 | 희망 항목의 저장·조회·삭제만 만든다. 서류 받기(메일·업로드), 운영자 확인 절차, 관리자 화면, 알림은 만들지 않는다 | 지휘 세션 |
| 2 | 받는 항목 | 위 세 항목. 화면의 "공식 발매·실연 참여·공연 활동" 한 칸은 두 항목으로 나눈다. 행사 관계자 항목, 작업물 이용 권리, 외부 채널이 본인 채널이라는 증빙은 받지 않는다 | 근거 문서(`TRUST-142`, `ADMIN-095` v1.17, 01 §4.3), 지휘 세션 확인 |
| 3 | 항목 모양 | 아티스트·항목마다 한 행이고, 처음 저장한 시각만 둔다. 처리 상태 열은 두지 않는다 | 설계 세션(권장안) |
| 4 | 이미 확인된 항목 | 증빙 확인 기록이 있는 항목도 희망할 수 있다. 서버는 두 표를 대조하지 않는다 | 설계 세션(10번 분리) |
| 5 | 엔드포인트 | `GET /api/v1/me/evidence-verification-wishes`, 항목별 `PUT`·`DELETE …/{verificationType}`. 저장과 삭제는 멱등이고 `204`다 | 설계 세션(비교표) |
| 6 | 요청 한도 | 새 `EVIDENCE_VERIFICATION_WISH`. 연달아 10건, 그 뒤 30초마다 1건(1시간 최대 130건), Redis 장애 때 `MEMORY_FALLBACK`. 저장·삭제가 함께 쓰고 조회는 쓰지 않는다 | 설계 세션(비교표) |
| 7 | 부를 수 있는 사람 | ARTIST만. 저장은 `ACTIVE`만, 조회·삭제는 정지 여부와 무관하다(탈퇴 뒤 새 요청은 NSU-167 인증 단계의 `401`, 계약 21 §5). 실명 본인확인을 요구하지 않는다. 시연 서버 공개 쓰기 차단은 그대로 걸린다 | 근거 문서(01 §3, 18 §4, 개인정보보호법 §36), 설계 세션 |
| 8 | 저장 | 새 표 `evidence_verification_wishes`(V38). 기본 키 `(artist_id, verification_type)`, 값 CHECK, 삽입 가드, 키 고정. 쓰기 트랜잭션은 `READ COMMITTED`와 `lock_timeout = '3s'` | 설계 세션(V31 선례) |
| 9 | 정지와 탈퇴 | 정지는 행을 지우지 않는다. 탈퇴는 이 표의 계정 상태 트리거가 같은 트랜잭션에서 지운다 | 근거 문서(`AUTH-162`), 지휘 세션 지시(V31 방식) |
| 10 | Trust Profile·배지와 분리 | 희망 항목은 `VerificationSource`가 아니고, 증빙 확인 기록 두 표와 연결하지 않는다. 원칙 테스트로 강제한다 | 지휘 세션(테스트로 강제) |
| 11 | 모듈 위치 | `verification.evidence`의 하위 패키지 `wish`. 모듈의 나머지 코드(기록 읽기)는 이 패키지와 표를 모른다 | 설계 세션(비교표) |
| 12 | 이름 | 용어 "증빙 확인 희망 항목", 경로 `evidence-verification-wishes`, 표 `evidence_verification_wishes`, OpenAPI 태그 `증빙 확인 희망 항목`. 경로의 항목 값은 응답과 같은 UPPER_SNAKE enum 값이다 | 설계 세션 |
| 13 | 알려진 한계와 화면 문구 | 희망 항목을 처리하는 사람과 절차가 없다. 화면은 저장해도 확인 항목과 배지가 바뀌지 않는다고 알린다. 서류를 받기 전에 갖출 것을 이 ADR에 적는다 | 지휘 세션 지시, 문구는 설계 세션 |

---

## 리뷰 이력과 정해진 것

### 사람이 정한 것 (다시 묻지 않는다)

| 결정 | 언제 | 내용 |
|---|---|---|
| 1번 범위 | 2026-12-12 | 지휘 세션이 A안(희망 항목 저장만)으로 정하고 사용자에게 알렸다. 2번의 근거 결정 셋(행사 관계자 항목 제외, 작업물 이용 권리 제외, 한 칸을 두 항목으로)도 그대로 받았다 |
| 10번 강제 | 2026-12-12 | 희망 항목만으로 Trust Profile의 "검증 완료"와 확인 배지가 켜지지 않음을 테스트로 강제한다. 배지의 입력은 Trust Profile `verifications`뿐이라, 서버 시험이 그 입력이 바뀌지 않음을 강제한다. 화면이 희망 항목을 배지에 넣지 않는 시험은 프론트 코드를 Slack 요청으로만 고치는 규칙 때문에 이 PR에 넣지 못하고 프론트에 요청한다(10번 4) |
| 13번 기록 | 2026-12-12 | 처리 절차가 없다는 한계, 화면 안내 문구, 서류를 받기 전에 갖출 것(처리방침, 보관 기한, 바이러스 검사, 운영자 절차), 탈퇴 때 이 표의 처리를 ADR에 적는다 |

### 회차별로 바꾼 것

| 회차 | 지적(Codex 설계 리뷰 20261212T053138Z-80e89894) | 바꾼 것 |
|---|---|---|
| 1 | 정지된 계정의 기존 행을 UPDATE로 다른 항목으로 바꿀 수 있다 | 소유자 고정을 키 고정으로 넓혔다. 키 두 열을 바꾸는 UPDATE를 모두 막아 새 조합은 INSERT(삽입 가드)로만 생긴다(8번, 계약 21 §10 키 고정) |
| 1 | 응답을 못 받은 PUT을 다시 보내면 다른 기기의 삭제를 되돌린다 | 화면은 자동으로 다시 보내지 않고 GET으로 맞춘 뒤 사용자가 다시 고른다(계약 21 §1·§9) |
| 1 | 확인 기록이 생긴 칸의 체크를 막으면 저장한 희망을 지울 수 없다 | 저장한 희망은 언제나 해제할 수 있다(계약 21 §9) |
| 1 | 토큰 없는 체험 모드에도 브라우저 값 삭제와 API 호출이 걸린다 | 서버 모드에서만 API를 부르고 정리한다(계약 21 §9) |
| 1 | #428 뒤 함수 재정의가 외부 계정 스캔 시험에 걸린다 | V35를 허용하는 모든 모듈 스캔에 재정의 마이그레이션을 더한다(9번, 머지 직전 할 일 6) |
| 1 | runbook 확인 조회가 표보다 먼저 배포될 수 있다 | (2)도 늦게 머지하는 쪽이 더한다("넘기는 것") |
| 1 | Redis 장애 때 Retry-After가 30초를 넘는다 | 30초 상한은 Redis로 셀 때로 한정하고 화면은 헤더 값을 따른다(계약 21 §5·§10) |
| 1 | (다음 단계 제안) 동시 출발 시험은 격리 수준을 확인하지 못할 수 있다, 가입 약관 버전 | 잠금 대기를 확인하는 "저장의 격리 수준" 시험을 더했다. 약관 행은 S4대로 서버 값과 같은 배포로 낸다 |

### PR 리뷰에서 바꾼 것 (PR #439, 강석윤 님, 2026-12-12)

| 지적 | 바꾼 것 |
|---|---|
| #428 전 창구 탈퇴 절차가 희망 항목의 남은 행을 확인하지 않는다(P2) | runbook demo_reset "창구로 받은 탈퇴 요청"에 0건 확인과 이미 탈퇴한 계정의 남은 행 삭제를, 그 3단계에 트리거 문장을 더했다(9번 "남은 행 정리", "넘기는 것") |
| SQL 쓰기 스캔이 SQL 없는 `delete(...)` 선언과 주석의 단어에도 맞는다(P2) | 스캔을 문장 형태(`INSERT INTO`, `UPDATE … SET`, `DELETE FROM`, `MERGE INTO`)로 좁히고, SQL 없는 선언·주석과 실제 SQL을 각각 시험한다(계약 21 §10 스캔 (3)) |
| 허용 값 목록이 요청 검증과 OpenAPI 스키마에 따로 있다(P3) | 세 값만 담은 enum 하나를 요청 검증, PUT·DELETE 경로 변수, 목록 응답 스키마가 함께 가리킨다(00 §10.1 "입력 보정"). 문자열로 받아 요청 한도 다음에 검증하는 순서와 응답 값은 그대로다 |

### 범위 밖

서류 접수 창구, 항목마다 인정하는 서류와 확인 기준, 운영자 확인 절차와 기록의 증빙 참조, 서류 보관·파기와 개인정보 처리, 확인 배지 기준, 희망 항목과 증빙 확인 기록의 연결(NSU-145 다음 단계). 관리자 화면·Admin API(NSU-80). 탈퇴 기능 자체(NSU-167). 행사 관계자의 검증 요소(`TRUST-142`, 별도 정책). 처리방침 개정(NSU-165).

---

## Context

2026-12-12 기준 상태는 다음과 같다.

- 화면(`frontend/src/features/my-page/components/profile-tab.jsx` 41~52행, 206~230행, `main` d4819116)은 역할별로 "추가 검증 희망 항목" 세 칸을 보인다.
  - 아티스트: 사업자등록정보, 작업물 이용 권리, 공식 발매·실연 참여·공연 활동.
  - 행사 관계자: 사업자등록정보 또는 고유번호, 행사 개최 증빙, 소속·주최 권한 증빙. 코드 주석은 "TRUST-142에 따라 정책 확정 전 임시 목록"이다.
  - "검토 희망 항목 저장" 버튼은 브라우저 저장소에만 쓰고 "검토 희망 항목만 저장했습니다. 인증 완료나 실제 검토 접수는 아닙니다."라고 알린다. 기기나 브라우저를 바꾸면 사라진다.
- 서버에는 [10](./10_evidence_verification_records.md)(D46)의 증빙 확인 기록 두 표와 운영자 runbook SQL이 있다. Trust Profile은 기록이 있는 항목만 `verifications`에 넣는다.
  - 10의 6번: NSU-145가 접수 창구와 서류 처리를 정하기 전까지 시연 서버의 팀 계정에만 기록한다.
  - 10의 12번: 세 항목은 확인 배지를 켜지 않고 목록에만 이름으로 보인다(external_links/00 5-2번).
- 시연 서버는 공개 쓰기 차단(identity_verification/00) 때문에 허용 목록 밖 계정의 `POST`·`PUT`·`DELETE`가 `403 DEMO_WRITE_NOT_ALLOWED`다.
- `SEC-118` v1.28: 사람이 서류 원본을 여는 기능(`ADMIN-096`) 전에 바이러스 검사가 있어야 한다.
- NSU-145 이슈(제목 "문의하기로 서류를 받아 아티스트 확인 배지를 주는 절차")의 작업 범위와 이 ADR이 맡는 부분은 다음과 같다.

| 이슈 작업 범위 | 1단계(이 ADR) | NSU-145에 남는 일 |
|---|---|---|
| 문의 창구 | 만들지 않는다. 아티스트는 희망 항목만 표시한다 | 서류를 받는 창구(메일 또는 업로드) |
| 받을 서류와 항목 매핑 | 항목 셋만 정했다. 외부 채널이 본인 채널이라는 증빙은 받지 않는다 | 항목별 인정 서류와 확인 기준, 외부 채널 증빙 |
| 운영자 확인 절차와 기록 | 절차는 없다. 확인 결과의 기록은 10의 두 표가 이미 맡는다 | 희망 항목을 보고 확인하는 절차, 반려·추가 자료 요청, 기한·알림, 감사 기록의 증빙 참조 |
| 서류 보관 기간과 개인정보 | 서류를 받지 않는다. 희망 항목은 지우거나 탈퇴할 때까지 둔다 | 서류 보관·파기 기한, 처리방침, 접근 통제 |
| 확인 배지 기준 | 바꾸지 않는다 | 배지 기준(NSU-110 `verified-badge.jsx`의 "팀 확정 필요") |

2026-12-12 설계 세션은 범위를 세 안으로 나눠 지휘 세션에 물었고(1번), 지휘 세션은 A안을 골랐다. 이 ADR은 A안의 API, 표, 분리 장치와 다음 단계로 넘길 것을 정한다.

---

## Rationale

### 1. 범위

| 관점 | A 희망 항목 저장만 (채택) | B 접수 + 운영자가 계정 이메일로 서류를 받아 확인 | C 접수 + 서류 파일 업로드 |
|---|---|---|---|
| 정확성 | 화면 문구("검토 접수 아님")와 서버 동작이 같다. 확인 결과는 기존 증빙 확인 기록과 Trust Profile이 그대로 맡는다 | 실제 확인 길이 생긴다. 항목별 인정 서류와 확인 기준을 새로 정해야 한다 | B와 같다 |
| 보안·개인정보 | 새로 받는 것은 어느 항목의 확인을 원하는지와 시각뿐이다. 서류와 사업자등록번호가 없다 | 사업자등록증(대표자 이름·주소·번호)을 팀 메일함에 받는다. 처리방침과 수집 동의 개정, 보관·파기 기한, 메일함 접근 통제, 법률 검토(`LEGAL-137`)가 필요하다. 10의 6번을 바꾼다 | B에 더해 서류 저장소 암호화, 열람 권한, 파기 작업이 필요하다. `SEC-118` v1.28 때문에 바이러스 검사가 먼저 있어야 한다 |
| 성능(응답 시간, 외부 호출 대기, 스레드·연결 점유, 재시도 비용) | 아티스트당 최대 3행, 조회 쿼리 1번. 외부 호출이 없다 | A와 차이 없음 | 업로드 대역과 S3 호출이 더해진다(곡 업로드 경로 재사용) |
| 메모리 | 차이 없음 | 차이 없음 | 업로드 버퍼(스트리밍이면 작다) |
| 확장성 | 이 표에 상태 열을 더해 B·C로 넓힐 수 있다 | 수동 처리라 접수가 늘면 감당하지 못한다 | 가장 좋다(관리자 화면이 생기면 그대로 쓴다) |
| 운영 부담 | 없다(운영자 절차 없음) | 메일 확인, 회신, 파기를 운영자가 맡는다. runbook SQL은 설계 리뷰 지적이 반복된 자리다 | 파기 작업과 바이러스 검사를 운영한다 |
| 사용자 경험 | 기기를 바꿔도 희망 항목이 남는다. 다만 저장해도 처리하는 사람이 없어 확인을 받는 길은 아직 없다(화면 문구로 알림) | 외부 아티스트도 확인을 받을 길이 생긴다. 시연 서버에서는 공개 쓰기 차단으로 효과가 없다 | 한 화면에서 제출한다. 시연 서버에서는 B와 같이 효과가 없다 |
| 구현량 | 표 1개와 API 셋 | A에 상태, runbook, 약관 문구, 법률 판단이 더해진다 | 가장 크다. NSU-258 업로드 코드와 겹친다 |

A가 이기는 관점은 보안·개인정보, 운영 부담, 정확성이다. 사용자 경험은 B·C가 낫지만, 시연 서버에서는 외부 계정의 쓰기가 막혀 그 이점이 생기지 않는다. 서류 수집은 처리방침, 보관 기한, 접근 통제, 바이러스 검사가 갖춰진 뒤에 연다(13번).

### 2. 받는 항목

- 받는 값은 10의 증빙 확인 기록이 담는 세 값과 같다(V12 `ck_evidence_verifications_type`). 같은 `VerificationType` 값을 쓰므로, 다음 단계에서 희망 항목과 기록을 이을 때 값을 바꿀 필요가 없다.
- 화면의 "공식 발매·실연 참여·공연 활동" 한 칸은 Trust Profile 항목 둘(`PERFORMANCE_PARTICIPATION`, `OFFICIAL_ACTIVITY`)에 걸친다. 기록이 항목마다 따로 있으므로 희망도 항목마다 받는다.

| 받지 않는 것 | 이유 |
|---|---|
| 행사 관계자 항목 셋 | `TRUST-142`: EVENT_PARTNER 검증 요소는 별도 정책 확정 전까지 임의로 추가하지 않는다. 화면의 행사 관계자 칸은 지금처럼 브라우저에 둔다 |
| 작업물 이용 권리 | `ADMIN-095` v1.17이 관리자 권리 검증을 없앴다. 곡의 권리는 곡을 올릴 때 확인한다. 화면에는 그 안내를 둔다(13번) |
| `IDENTITY`, `EXTERNAL_ACCOUNT`, `COPYRIGHT` | 운영자 확인이 아니라 각자의 경로가 만든다(본인확인 08, 외부 계정 연결 06, 곡 등록 04) |
| 외부 채널이 본인 채널이라는 증빙(이슈 작업 범위의 넷째 매핑) | Trust Profile에 이 증빙을 나타낼 항목이 없고, 무엇을 증빙으로 인정할지도 정하지 않았다. NSU-145에 남긴다 |

### 3. 항목 모양: 처리 상태를 두지 않는다

| 관점 | 행이 있으면 희망 (채택) | 처리 상태 열(`WISHED`·`IN_REVIEW` 등) | 아티스트당 한 행에 항목 집합 |
|---|---|---|---|
| 정확성 | 처리 상태를 나타내지 않으므로 화면이 "검토 중" 같은 말을 쓸 근거가 없다 | 처리하는 사람이 없는데 상태 값이 있으면 "접수됨"으로 읽힌다. 화면 문구("접수 아님")와 어긋난다 | 항목별 시각을 둘 수 없다. 두 기기의 저장이 집합 전체를 서로 덮는다 |
| 보안·개인정보 | 항목과 시각뿐이다 | 차이 없음 | 차이 없음 |
| 성능 | 아티스트당 최대 3행, 기본 키 조회 | 차이 없음 | 한 행이라 조금 작다. 차이는 무시할 만하다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 다음 단계가 상태 열을 기본값과 함께 더할 수 있다. 기존 행은 그대로이고, 응답에는 필드 추가라 깨지지 않는다(00 §3) | 지금 상태 이름을 정하면 아직 없는 절차를 미리 묶는다 | 항목마다 상태를 두기 어렵다 |
| 운영 부담 | 차이 없음 | 상태 전이 규칙을 관리한다 | 차이 없음 |
| 사용자 경험 | 체크 여부만 보인다 | 상태를 보이지 않으면 같다 | 같다 |
| 구현량 | 가장 작다 | CHECK와 전이 규칙 | 배열 검증 |

### 4. 이미 확인된 항목도 희망할 수 있다

- 거절하려면 희망 항목 코드가 증빙 확인 기록 표를 읽어야 한다. 10번의 분리(희망 항목은 기록과 연결하지 않는다)를 깨뜨린다.
- 확인된 항목의 희망은 해가 없다. 처리 절차가 없고, 희망은 Trust Profile에 들어가지 않는다.
- 화면은 본인 Trust Profile(01 §3)의 `verifications`에 그 항목이 있으면 칸 옆에 "확인됨"을 보이고 체크를 막을 수 있다(계약 21 §9). 이 "확인됨"은 Trust Profile의 값이고 희망 항목의 상태가 아니다.
- 기록이 나중에 취소돼도 희망 행은 그대로다. 확인된 항목의 희망을 어떻게 다룰지는 처리 절차를 만드는 단계가 정한다.

### 5. 엔드포인트: 항목별 `PUT`·`DELETE`

| 관점 | 항목별 `PUT`·`DELETE` (채택) | 전체 집합 `PUT`(본문에 항목 배열) | 아티스트 프로필(09)에 필드로 넣기 |
|---|---|---|---|
| 정확성 | 항목마다 따로 바뀐다. 두 기기가 다른 항목을 바꿔도 서로 덮지 않는다. 항목별 `wishedAt`을 지킨다 | 마지막 요청이 집합 전체를 덮는다. 두 기기가 다른 항목을 고치면 앞의 변경이 사라진다. 막으려면 버전 검사(`If-Match`)가 필요하다. 다시 보낸 항목의 `wishedAt`을 지키려면 비교 로직이 필요하다 | 프로필 전체 교체(09 §4)에 섞여 프로필 저장과 희망 항목이 서로 덮는다. 프로필과 Trust 정보가 한 계약에 섞인다 |
| 보안·개인정보 | 차이 없음(모두 `/me`, ARTIST) | 차이 없음 | 차이 없음 |
| 성능 | 바꾼 항목마다 요청 하나(저장 한 번에 최대 3번). 요청마다 짧은 트랜잭션이고 외부 호출이 없다 | 요청 하나 | 요청 하나지만 프로필 전체를 다시 보낸다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 다음 단계가 항목에 상태나 제출 정보를 더해도 그 항목의 자원에 더한다 | 집합 모양을 바꿔야 한다 | 프로필 계약이 커진다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 저장 버튼 하나에 바뀐 항목만 차례로 보낸다. 중간에 실패하면 일부만 바뀌므로 화면이 다시 조회해 맞춘다 | 한 번에 성공하거나 실패한다 | 프로필 저장과 함께 저장된다 |
| 구현량 | 엔드포인트 셋 | 엔드포인트 둘과 비교 로직 | 다른 계약(09) 변경 |

- 항목별 안이 이기는 관점은 정확성(덮어쓰기 없음, 시각 유지)과 확장성이다. 사용자 경험은 거의 같다.
- 선례: 계약 18 관심 아티스트(항목별 `PUT`·`DELETE`, 멱등), GitHub의 별표 API(`PUT`·`DELETE /user/starred/{owner}/{repo}`).
- 목록은 최대 3개라 페이지를 나누지 않는다(00 §5 "크기가 정책으로 고정된 응답", 06의 `items` 모양). 한 항목만 묻는 조회는 두지 않는다.

### 6. 요청 한도: 새 `EVIDENCE_VERIFICATION_WISH`

| 관점 | 새 한도, 10건·30초마다 1 (채택) | `PROFILE` 재사용(10건·2분마다 1) | 한도 없음 |
|---|---|---|---|
| 정확성 | 같은 화면의 프로필 저장과 따로 센다 | 희망 항목 저장(최대 3건)이 프로필 예산을 쓴다. 같은 화면에서 프로필을 저장하다 `429`가 날 수 있다(`ARTIST_SCHEDULE`를 `PROFILE`과 나눈 이유와 같다) | 차이 없음 |
| 보안·개인정보 | 계정 하나의 쓰기 폭주를 막는다 | 같다 | 한 계정이 쓰기를 끝없이 보내 DB 쓰기와 WAL을 늘릴 수 있다. 로그인 사용자 쓰기에 한도를 두는 user_request_limit/00 원칙과 어긋난다 |
| 성능 | 요청마다 Redis 확인 한 번(장애 때 메모리) | 같다 | 없음 |
| 메모리 | 계정마다 Redis 키 하나(만료 있음) | 기존 키를 쓴다 | 없음 |
| 확장성 | 차이 없음(Redis 공유, 서버 수 설정) | 차이 없음 | 차이 없음 |
| 운영 부담 | 설정 두 줄 | 없음 | 없음 |
| 사용자 경험 | 저장 한 번이 최대 3건이라 세 번 연달아 저장해도(9건) 걸리지 않는다 | 프로필 저장과 섞이면 걸릴 수 있다 | 걸리지 않는다 |
| 구현량 | enum 한 줄, 설정 두 줄, 테스트 고정값 | 어노테이션만 | 없음 |

- 30초마다 1건이면 1시간 최대 130건이다. 실제 사용(가끔 체크를 바꿈)보다 넉넉하고, 쓰기 폭주보다 훨씬 작다.
- Redis 장애 때는 메모리로 센다(`MEMORY_FALLBACK`). 요청 하나가 짧은 쓰기 트랜잭션이고, 잘못 허용해도 피해가 아티스트당 최대 3행인 표의 한 행이다. `REJECT`는 Redis 장애 때 정상 사용까지 막는다.

### 7. 부를 수 있는 사람

- ARTIST만 부른다. EVENT_PARTNER는 세 경로 모두 `403 ACCESS_DENIED`다(`TRUST-142`). `SecurityConfig` URL 규칙과 `@PreAuthorize("hasRole('ARTIST')")`가 막는다.
- 저장은 `ACTIVE` ARTIST만 한다. 정지된 계정이 새 정보를 쓰지 못하게 하는 기존 쓰기 규칙(09 §4.1, 18 §3)과 같다.
- 조회와 삭제는 계정 상태를 보지 않아 정지된 계정도 부를 수 있다. 탈퇴 뒤 새 요청은 NSU-167 인증 단계에서 `401`이다(계약 21 §5). 본인 정보 조회(01 §3)와 정보주체의 삭제 요구(개인정보보호법 §36, 18 §4)를 막지 않기 위해서다. 삭제는 정보를 줄이기만 한다.
- 실명 본인확인(`IDENTITY`)을 요구하지 않는다. 희망 항목은 의사 표시뿐이고 서류를 받지 않는다. 본인확인을 요구하면 해가 없는 표시까지 막는다. 서류를 받는 단계가 본인확인 요구 여부를 정한다(13번).
- 시연 서버의 공개 쓰기 차단(00 §8)은 저장·삭제에 그대로 걸린다. 시연 서버에서는 허용 목록의 팀 계정만 저장할 수 있다.

### 8. 저장과 동시성

- 표 `evidence_verification_wishes`는 `(artist_id, verification_type, wished_at)`이다. 기본 키 `(artist_id, verification_type)`가 같은 항목을 한 행으로 만든다.
- `verification_type`은 `VARCHAR(32)`와 CHECK 세 값이다(V12와 같은 방식). 앱 검사(계약 21 §1), 이 표의 CHECK, V12의 CHECK가 같은 집합임을 시험으로 대조한다.
- `artist_id`는 `users(id)`를 참조하고 `ON DELETE`가 없다. `users` 행은 탈퇴해도 남기 때문이다.
- 인덱스는 기본 키 하나다. 목록·삭제·탈퇴 파기·FK 검사가 모두 `artist_id`로 시작하는 조건이다.
- 삽입 가드 트리거가 `ACTIVE` ARTIST에게만 행을 넣는다. 같은 트랜잭션에서 `users` 행을 `FOR SHARE`로 잠그고 확인한다. 운영자 SQL도 막는다.
- 키 고정 트리거가 행의 `artist_id`나 `verification_type`을 바꾸는 UPDATE를 거절한다. 가드는 INSERT에만 있으므로, 행을 다른 사용자(탈퇴한 사용자 포함)에게 옮기거나 정지된 계정의 기존 행을 다른 항목으로 바꿔 가드를 피하는 길을 막는다. 원칙은 "새 (아티스트, 항목) 조합은 INSERT로만 생긴다"이고, 키를 바꾸는 모든 UPDATE를 한 트리거가 막는다(설계 리뷰 지적 반영).
- 저장 트랜잭션은 `users` 행 `FOR SHARE`(`ArtistWriteAccess.require`) 다음에 `INSERT … ON CONFLICT DO NOTHING`이다. 같은 항목의 동시 저장은 뒤의 INSERT가 앞의 커밋을 기다린 뒤 아무것도 하지 않는다.
- 쓰기 트랜잭션은 `READ COMMITTED`를 지정한다. DB 기본값에 맡기지 않는다.
  - `REPEATABLE READ`에서는 기다린 INSERT가 자기 스냅숏 뒤에 커밋된 행과 부딪혀 `40001`로 끝날 수 있다(위 "확인한 버전"). 그러면 `500`이다.
  - `REPEATABLE READ`에서는 삭제가 다른 트랜잭션이 지우고 커밋한 행을 기다린 뒤 `40001`로 끝난다(18 §6.2와 같다).
- 잠금 대기는 잠금마다 3초다(`SET LOCAL lock_timeout = '3s'`). `55P03`·`40P01`은 `503 EVIDENCE_VERIFICATION_WISH_BUSY`이고 아무것도 바뀌지 않는다. WARN에는 SQLSTATE만 남긴다(18과 같다).
- 동시에 일어나는 일과 결과는 계약 21 §6.3 표에 있다.

### 9. 정지와 탈퇴: 이 표의 트리거

- 정지(`SUSPENDED`)는 행을 지우지 않는다(`AUTH-162`). 정지된 아티스트는 새로 저장하지 못하고, 조회·삭제는 할 수 있다.
- 탈퇴하면 그 아티스트의 행을 같은 트랜잭션에서 지운다. 장치는 셋을 비교했다.

| 관점 | 이 표의 계정 상태 트리거 (채택) | 탈퇴 함수(#428 `withdraw_account()`)에 삭제 더하기 | 운영자 runbook만 |
|---|---|---|---|
| 정확성 | 상태가 `WITHDRAWN`으로 바뀌는 모든 길(탈퇴 API, 운영자 절차, 상태만 바꾼 SQL)에서 지운다 | 함수를 부르는 길에서만 지운다. 상태만 바꾼 SQL은 행을 남긴다 | 운영자가 빠뜨리면 남는다 |
| 보안·개인정보 | `AUTH-162` 즉시 파기를 DB가 보장한다 | 함수 경로에서만 보장한다 | 사람에게 기댄다 |
| 성능 | 탈퇴 UPDATE에 기본 키 앞부분으로 찾는 DELETE 한 문장이 더해진다 | 같은 한 문장 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 탈퇴할 때의 파기는 #428과 머지 순서가 상관없다. 상태 트리거가 돌지 않은 계정의 남은 행 정리만 늦게 머지하는 쪽이 `withdraw_account()`에 한 줄을 더한다(아래) | #428이 먼저 머지돼야 한다. 함수 전체를 다시 정의하는 마이그레이션이 #428의 다음 변경과 부딪힌다 | 해당 없음 |
| 운영 부담 | 없다 | 함수 정의가 두 마이그레이션에 나뉘어 대조하기 어렵다 | 탈퇴마다 수동 SQL |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 함수와 트리거 하나 | 긴 함수 전체를 복사해 고친다 | runbook 한 줄 |

- 선례: V11·V25·V29·V31이 같은 모양의 트리거로 지운다. #428의 V35 주석은 "CREATE TABLE로 회원 데이터를 더하는 마이그레이션은 이 함수(또는 V31처럼 자기 트리거)에 파기를 더한다"고 적었고, #428의 authentication/02 D4는 트리거로 처리하는 표를 나열한다.
- 조건은 V29·V31과 같다: `NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN'`.
- 탈퇴 트랜잭션이 `READ COMMITTED`가 아니면 트리거가 예외를 던져 탈퇴를 롤백한다. `REPEATABLE READ` 스냅숏은 탈퇴 직전에 커밋된 희망 항목을 보지 못해 행을 남길 수 있기 때문이다.
- V31과 달리 지울 행을 먼저 잠그지 않는다. 행마다 주인이 한 명이라, 서로 다른 아티스트의 탈퇴는 같은 행을 지우지 않는다. 같은 아티스트의 행을 지우는 다른 쓰기(삭제 API, 운영자의 항목별 삭제)는 한 문장이 한 행만 잠그므로 교착의 고리를 만들지 않는다.
- 남은 행 정리: #428의 `withdraw_account()`는 이미 탈퇴한 계정에 다시 부르면, 상태 트리거가 돌지 않은 채 `WITHDRAWN`이 된 계정(트리거를 끄고 바꾼 상태, 백업 복원)의 남은 행을 지운다. 트리거로 지우는 V11·V25·V29·V31의 표도 그 분기에서 다시 지운다. 이 표도 같은 분기에서 지운다. #428이 배포되기 전에는 창구 탈퇴가 runbook [demo_reset](../../runbook/demo_reset.md) "창구로 받은 탈퇴 요청"을 따른다. 그 절차가 이 표의 0건 확인과, 이미 `WITHDRAWN`인 계정의 남은 행 삭제를 맡는다(PR 리뷰 지적 반영).
  - 늦게 머지하는 PR이 더한다. #428이 늦으면 V35의 그 분기에 `DELETE FROM evidence_verification_wishes WHERE artist_id = p_user_id;` 한 줄을 더한다.
  - 이 PR이 늦으면 이 PR의 마이그레이션이 병합 기준의 `withdraw_account()`를 `CREATE OR REPLACE`로 다시 정의해 그 한 줄만 더하고, V35처럼 `search_path`를 다시 고정한다.
  - 결과(2026-12-12): #428이 먼저 머지됐다(V36). V38이 V36 본문을 그대로 옮기고 그 한 줄만 더했다. 뒤에 이 함수를 다시 정의하는 마이그레이션은 V38 본문을 기준으로 한다. 그 줄이 빠지면 남은 행 시험(`AccountWithdrawalProcedureIntegrationTest`의 "상태 트리거가 돌지 않고 탈퇴 상태가 된 계정")이 실패한다.
  - 그 함수 본문은 다른 모듈의 표(`external_accounts`, `evidence_verifications` 등)를 부른다. 그래서 V35를 허용 목록에 둔 모든 모듈 스캔 시험(#428 기준 `EvidenceVerificationDisplayOnlyScanTest`, `ExternalAccountDisplayOnlyScanTest`)의 허용 목록에 이 PR의 마이그레이션을 더하고 함께 돌린다. 장치는 "V35를 허용하는 스캔은 탈퇴 함수를 다시 정의한 마이그레이션도 허용한다"이고, 머지 때 `git grep V35__account_withdrawal backend/src/test`로 대상을 찾는다(설계 리뷰 지적).
  - 시험은 #428의 "상태 트리거가 돌지 않고 탈퇴 상태가 된 계정" 시험의 끈 트리거 목록에 이 표의 트리거를 더하고 이 표의 행을 확인한다.
- 이 PR은 authentication/02를 고치지 않는다(강석윤 님 문서). D4 표는 NSU-167에 넘긴다. 탈퇴 시험, `withdraw_account()`, runbook 확인 조회에 이 표를 더하는 일은 늦게 머지하는 쪽이 한다("넘기는 것").

### 10. Trust Profile·확인 배지와 분리

희망 항목은 증빙이 아니다. Trust Profile에 들어가면 확인하지 않은 항목이 "검증 완료"로 보인다. 그래서 네 장치로 떼어 놓는다.

1. 희망 항목 패키지에는 `VerificationSource` 구현이 없다. Trust Profile은 `CompositeVerificationReader`가 모든 `VerificationSource` 빈을 합쳐 만들므로(01 §7) 희망 항목이 들어갈 입구가 없다.
2. 희망 항목 코드는 증빙 확인 기록 두 표를 읽거나 쓰지 않는다. 기록 읽기 코드는 희망 항목의 표와 패키지를 모른다. 스캔 테스트가 문자열로 확인한다.
3. 10의 5번("앱에는 쓰기 코드가 없다")은 기록 두 표의 규칙으로 남는다. 모듈의 `wish` 밖에 SQL 쓰기 문장이 없음을 스캔으로 확인한다.
4. 확인 배지는 화면이 `trustProfile.verifications`로만 그린다(01 §4). 서버가 희망 항목을 Trust Profile에 넣지 않으므로 배지도 켜지지 않는다. 화면이 희망 항목을 배지 계산(`describeVerifications`, `badgeView`)에 넣지 않는 테스트는 프론트에 요청한다(계약 21 §9). 이 PR은 프론트 코드를 고치지 않으므로, 화면 쪽 시험이 생기기 전까지는 배지 쪽 강제가 서버 입력까지다(알려진 한계).

시험은 계약 21 §10 "Trust Profile·배지와 분리" 표다.

### 11. 모듈 위치: `verification.evidence.wish`

| 관점 | `verification.evidence`의 하위 패키지 `wish` (채택) | 새 최상위 패키지 | `verification.evidence` 패키지 바로 아래 |
|---|---|---|---|
| 정확성 | 희망 항목과 기록이 한 모듈에 있고, 둘 사이의 경계는 하위 패키지 스캔이 지킨다 | 표 이름이 `evidence_verification`을 담아 10의 9번 스캔(모듈 밖 금지)에 걸린다. 표 이름을 바꾸면(예: `verification_wishes`) 다른 검증과 헷갈린다 | 10의 "쓰기 메서드를 두지 않는다" 규칙과 한 패키지에 섞인다 |
| 보안·개인정보 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 다음 단계(희망 항목과 기록 잇기)가 같은 모듈 안의 일이다 | 다음 단계가 모듈 경계를 넘어 스캔 예외를 늘린다 | 하위 패키지와 같다 |
| 운영 부담 | 차이 없음 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 스캔 테스트에 하위 패키지 규칙 | 스캔 예외 추가 | 규칙 문구 수정 |

### 12. 이름

- 용어는 "증빙 확인 희망 항목"이다. 10의 "증빙 확인 기록"과 짝을 이루고, 확인을 원한다는 뜻만 담는다.
  - 피하는 말: 검증 신청, 인증 요청, 검토 접수, 서류 제출. 있지 않은 절차를 떠올리게 한다.
- 경로는 `/api/v1/me/evidence-verification-wishes`다(00 §2: 소문자 kebab-case, 컬렉션은 복수형).
- 경로의 항목 값은 응답의 `verificationType`과 같은 UPPER_SNAKE 값이다(예: `…/BUSINESS_REGISTRATION`).
  - 00 §2의 kebab-case는 고정된 경로 조각의 규칙이다. `{verificationType}`은 `{artistId}`처럼 값이고, enum 값은 00 §2대로 UPPER_SNAKE다.
  - 철자가 하나라 화면이 목록 응답의 값을 그대로 삭제 경로에 넣는다. kebab-case 별칭을 두면 한 값에 철자가 둘이 된다.
- 표는 `evidence_verification_wishes`, 코드 이름은 `EvidenceVerificationWish…`, 새 오류 코드는 `EVIDENCE_VERIFICATION_WISH_BUSY`, 요청 한도는 `EVIDENCE_VERIFICATION_WISH`, OpenAPI 태그는 `증빙 확인 희망 항목`이다.

### 13. 알려진 한계, 화면 문구, 서류를 받기 전에 갖출 것

**알려진 한계.** 희망 항목을 저장해도 처리하는 사람과 절차가 없다. 아티스트가 확인을 받는 길은 아직 없다. 그래서 화면은 저장해도 확인 항목과 배지가 바뀌지 않는다고 알린다. 시연 서버에서는 공개 쓰기 차단 때문에 팀 계정만 저장할 수 있다.

**요청 한도와 커넥션 풀.** 요청 한도의 연달아 10건은 Hikari 풀 기본 크기 10과 같다. 한 계정의 `users` 행이 3초 넘게 잠긴 동안 그 계정이 저장을 연달아 10건 보내면, 풀을 최대 3초 동안 모두 쥘 수 있다(구현 뒤 `backend-verify` LOW). 한도를 바꾸지 않고 둔다. 잠금 대기가 3초로 끝나고, 관심 아티스트(연달아 20건)가 같은 구조이며, 그 계정의 행이 오래 잠기는 좁은 조건에서만 생기기 때문이다.

**화면 문구**(계약 21 §9). 확정은 프론트 담당이 한다. 처리를 약속하는 문장(예: "곧 확인해 드립니다")은 쓰지 않는다.

| 자리 | 문구 |
|---|---|
| 칸 제목 | 증빙 확인 희망 항목 |
| 설명 | 운영자의 증빙 확인을 받고 싶은 항목을 표시해 둘 수 있습니다. |
| 저장한 뒤 | 저장했습니다. 지금은 운영자 확인 절차가 없어 프로필의 확인 항목과 배지는 바뀌지 않습니다. |
| 작업물 이용 권리 칸 자리 | 작업물 이용 권리는 곡을 올릴 때 확인합니다. |
| 희망 항목의 상태로 쓰지 않는 말 | 확인됨, 검토 중, 접수됨, 신청 완료. Trust Profile `verifications`에 있는 항목 옆에 "확인됨"을 보이는 것은 희망 항목의 상태가 아니므로 예외다(계약 21 §9) |

**서류를 받기 전에 갖출 것**(B·C안으로 넓힐 때). 다음이 갖춰지기 전에는 서류를 받지 않는다.

1. 개인정보: 처리방침과 수집 동의 개정(NSU-165), 서류의 보관·파기 기한, 법률 검토(`LEGAL-137`).
2. 바이러스 검사: `SEC-118` v1.28에 따라 사람이 서류 원본을 열기 전에 검사한다. 메일 첨부도 같다.
3. 보관과 접근 통제: 업로드(C)면 서류 저장소 암호화, 열람 권한, 파기 작업. 메일(B)이면 팀 메일함 접근 통제와 파기.
4. 운영자 절차: 항목별 인정 서류와 확인 기준, 반려와 추가 자료 요청, 처리 기한과 알림, 감사 기록의 증빙 참조(10의 7번은 증빙 사본을 남기지 않는다), 운영자 화면(NSU-80). 제출을 받아 반려하는 절차는 `ADMIN-095` v1.24 초안이 접수 창구(NSU-145)에 맡겼다. 반려와 추가 자료 요청의 정책은 SSOT에 아직 없어 그때 정한다.
5. 함께 정할 것: 본인확인 요구 여부, 희망 항목과 기록의 연결(처리 상태 열), 배지 기준(external_links/00 5-2번), 행사 관계자 항목(`TRUST-142`), 외부 채널 증빙, 10의 6번(팀 계정만 기록) 해제, 국세청 사업자등록 상태조회 API(10의 10번), 운영 서버의 실사용자 공개(시연 서버는 공개 쓰기 차단).

---

## 설계

### 모듈과 패키지

- 새 하위 패키지 `com.nsu.capstone.verification.evidence.wish`에 파일 넷을 둔다. 공개 타입은 컨트롤러와 응답 DTO뿐이다.
- 네 파일을 하위 패키지 없이 한 패키지에 둔다. 그래서 서비스와 표 접근 클래스를 package-private으로 둘 수 있고, 다른 패키지는 이 표를 쓰는 코드를 부를 수 없다. 관심 아티스트(18)는 application·presentation·repository로 나눠 `SavedArtistTable`이 `public`이어야 했다. 이 표는 파일이 넷뿐이라 나누지 않는다.
- 이 패키지가 쓰는 것: `identity.application.ArtistWriteAccess`, `trust.profile.domain.VerificationType`, `global`(`ErrorCode`, `BusinessException`, `ErrorResponse`, `UserRequestLimit`, `RequestBudget`).
- 이 패키지를 쓰는 곳은 없다. 같은 모듈의 `EvidenceVerificationSource`·`AdminEvidenceLedger`도 쓰지 않는다(10번).
- 모듈 밖 파일(`SecurityConfig`, `ErrorCode`, `RequestBudget`, 요청 한도 설정)에는 하이픈 경로와 대문자 이름만 쓴다. 표 이름과 패키지 이름(밑줄·점)은 10의 9번 스캔에 걸린다.

### 요청 흐름

- 조회: 컨트롤러 → `SELECT` 한 문장 → `VerificationType` 선언 순서로 정렬 → `{"items": [...]}`.
- 저장: 요청 한도(AOP) → 컨트롤러가 경로 값을 검사(`400`) → 트랜잭션(`READ COMMITTED`) → `SET LOCAL lock_timeout = '3s'` → `ArtistWriteAccess.require`(`FOR SHARE`, `403`) → `INSERT … ON CONFLICT DO NOTHING` → 커밋 → `204`.
- 삭제: 요청 한도 → 경로 값 검사 → 트랜잭션(`READ COMMITTED`) → `SET LOCAL lock_timeout = '3s'` → `DELETE` 한 문장 → `204`.
- 경로 값은 문자열로 받아 컨트롤러에서 바꾼다. 그래야 요청 한도(`429`)가 값 검사(`400`)보다 먼저다(18과 같다).

### 타입 스케치

```java
package com.nsu.capstone.verification.evidence.wish;

@RestController
@ApiResponse(responseCode = "401", description = "AUTHENTICATION_REQUIRED",
        content = @Content(schema = @Schema(implementation = ErrorResponse.class)))
@Tag(name = "증빙 확인 희망 항목")
@PreAuthorize("hasRole('ARTIST')")
@RequestMapping("/api/v1/me/evidence-verification-wishes")
@RequiredArgsConstructor
public class EvidenceVerificationWishController {

    private final EvidenceVerificationWishes wishes;

    // 에러·성공 @ApiResponse는 00 §10.1대로 단다(SavedArtistController와 같다)
    @GetMapping
    @ApiResponse(responseCode = "200")
    public EvidenceVerificationWishListResponse list(@AuthenticationPrincipal Jwt jwt) { … }

    @PutMapping("/{verificationType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.EVIDENCE_VERIFICATION_WISH)
    public void save(@AuthenticationPrincipal Jwt jwt,
            @Parameter(schema = @Schema(allowableValues = {"BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY"}))
            @PathVariable String verificationType) { … }   // 문자열로 받아 parse → 400

    @DeleteMapping("/{verificationType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @UserRequestLimit(RequestBudget.EVIDENCE_VERIFICATION_WISH)
    public void delete(@AuthenticationPrincipal Jwt jwt, … String verificationType) { … }
}

/** 목록 응답. 항목은 최대 3개라 페이지가 없다(00 §5). */
public record EvidenceVerificationWishListResponse(List<Item> items) {
    public record Item(
            @Schema(allowableValues = {"BUSINESS_REGISTRATION", "PERFORMANCE_PARTICIPATION", "OFFICIAL_ACTIVITY"})
            VerificationType verificationType,
            String wishedAt) {}   // 00 §4: +09:00, 초 단위(SavedArtistResponse와 같은 방식)
}

/** 희망 항목의 조회·저장·삭제. 이 패키지 밖에서 부르지 않는다. */
@Slf4j
@Service
@RequiredArgsConstructor
class EvidenceVerificationWishes {

    /** 받는 값. 응답 순서는 VerificationType 선언 순서(01 §4.3)다. */
    static final Set<VerificationType> WISHABLE =
            EnumSet.of(BUSINESS_REGISTRATION, PERFORMANCE_PARTICIPATION, OFFICIAL_ACTIVITY);

    /** 정확히 세 값만 받는다(대소문자 구분). 아니면 BusinessException(INVALID_VERIFICATION_TYPE). */
    static VerificationType parse(String raw) { … }

    List<Wish> list(UUID artistId) { … }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    void save(UUID artistId, VerificationType type) { … }   // limitLockWait → ArtistWriteAccess.require → insertIfAbsent(clock.instant())

    @Transactional(isolation = Isolation.READ_COMMITTED)
    void delete(UUID artistId, VerificationType type) { … } // limitLockWait → delete

    // 55P03·40P01 → BusinessException(EVIDENCE_VERIFICATION_WISH_BUSY). WARN에는 SQLSTATE만(SavedArtists와 같다)
}

/** evidence_verification_wishes 표 접근(JdbcClient). */
@Repository
@RequiredArgsConstructor
class EvidenceVerificationWishTable {
    @Transactional(propagation = Propagation.MANDATORY)
    void limitLockWait() { … }   // SET LOCAL lock_timeout = '3s'
    List<Wish> findByArtist(UUID artistId) { … }
    void insertIfAbsent(UUID artistId, VerificationType type, Instant wishedAt) { … }
    void delete(UUID artistId, VerificationType type) { … }
}
```

- 메서드의 접근 수준과 내부 값 타입(`Wish` 등)은 구현 세션이 기존 패턴(`SavedArtists`, `SavedArtistTable`)에 맞춰 정한다. 공개 타입을 늘리지 않는다. 트랜잭션 설정이 실제로 걸리는지는 동시 저장(같은 항목)과 겹친 삭제 시험(계약 21 §10)이 확인한다.
- `wishedAt`은 앱 `Clock`으로 정한다. DB 기본값을 두지 않는다(V31과 같다).

### 저장 (Flyway `V38`)

```sql
-- 증빙 확인 희망 항목 (API 21, ADR artist_trust_architecture/11 D47).
-- FK를 만들고 users에 트리거를 걸 때 users 잠금이 필요하다. 3초 안에 얻지 못하면 마이그레이션을 실패시킨다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE evidence_verification_wishes (
    artist_id         UUID        NOT NULL REFERENCES users (id),
    verification_type VARCHAR(32) NOT NULL,
    wished_at         TIMESTAMPTZ NOT NULL,
    CONSTRAINT evidence_verification_wishes_pkey PRIMARY KEY (artist_id, verification_type),
    -- 운영자 확인 대상 세 항목(V12와 같은 값). 값을 바꿀 때 VerificationType·앱 검사와 같은 PR에서 고친다
    CONSTRAINT ck_evidence_verification_wishes_type
        CHECK (verification_type IN ('BUSINESS_REGISTRATION', 'PERFORMANCE_PARTICIPATION', 'OFFICIAL_ACTIVITY'))
);
-- 인덱스를 따로 두지 않는다. 기본 키가 artist_id로 시작해 목록·삭제·탈퇴 파기·FK 검사를 모두 덮는다

-- 트리거 함수는 search_path를 고정하고 표를 트리거가 걸린 표의 스키마(TG_TABLE_SCHEMA)로 한정한다(V29·V31과 같은 장치).

-- 삽입 가드: ACTIVE ARTIST만
CREATE FUNCTION evidence_verification_wishes_require_active_artist() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    artist_ok boolean;
BEGIN
    EXECUTE format('SELECT role = ''ARTIST'' AND status = ''ACTIVE'' FROM %I.users WHERE id = $1 FOR SHARE',
                   TG_TABLE_SCHEMA)
        INTO artist_ok USING NEW.artist_id;
    IF artist_ok IS NOT TRUE THEN
        RAISE EXCEPTION '증빙 확인 희망 항목은 ACTIVE ARTIST만 저장한다'
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_evidence_verification_wishes_before_insert
    BEFORE INSERT ON evidence_verification_wishes
    FOR EACH ROW
    EXECUTE FUNCTION evidence_verification_wishes_require_active_artist();

-- 키 고정: 가드는 INSERT에만 있으므로 키 두 열(아티스트, 항목)을 바꾸는 UPDATE는 막는다.
-- 그래서 새 (아티스트, 항목) 조합은 모두 INSERT로만 생기고 삽입 가드를 지난다. users를 잠그지 않는다
CREATE FUNCTION evidence_verification_wishes_keep_key() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION '증빙 확인 희망 항목의 아티스트와 항목은 바꿀 수 없다'
        USING ERRCODE = 'check_violation';
END $$;

CREATE TRIGGER trg_evidence_verification_wishes_fixed_key
    BEFORE UPDATE OF artist_id, verification_type ON evidence_verification_wishes
    FOR EACH ROW
    WHEN (OLD.artist_id IS DISTINCT FROM NEW.artist_id
          OR OLD.verification_type IS DISTINCT FROM NEW.verification_type)
    EXECUTE FUNCTION evidence_verification_wishes_keep_key();

-- 탈퇴 파기(ADR D47 9번). 행마다 주인이 한 명이라 V31처럼 미리 잠그지 않는다
CREATE FUNCTION evidence_verification_wishes_erase_on_withdrawal() RETURNS trigger
LANGUAGE plpgsql
SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    -- REPEATABLE READ에서는 탈퇴 스냅숏 뒤에 커밋된 희망 항목을 보지 못해 남길 수 있다
    IF current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION '탈퇴는 READ COMMITTED에서만 처리한다(증빙 확인 희망 항목 파기): %',
            current_setting('transaction_isolation');
    END IF;
    EXECUTE format('DELETE FROM %I.evidence_verification_wishes WHERE artist_id = $1', TG_TABLE_SCHEMA)
        USING NEW.id;
    RETURN NULL;
END $$;

CREATE TRIGGER trg_users_erase_evidence_verification_wishes_on_withdrawal
    AFTER UPDATE OF status ON users
    FOR EACH ROW
    WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')
    EXECUTE FUNCTION evidence_verification_wishes_erase_on_withdrawal();
```

- 이름은 모두 63바이트 안이다(가장 긴 `trg_users_erase_evidence_verification_wishes_on_withdrawal`이 58바이트).
- `users`의 탈퇴 트리거는 이름 순서로 돈다(PostgreSQL 18 문서 37.1). 이 트리거는 다른 표를 건드리지 않으므로 순서와 상관없다. 격리 수준 검사의 예외 메시지는 `users`의 `AFTER UPDATE OF status` 트리거(V11·V25·V29·V31·V38) 가운데 이름이 가장 앞인 이 트리거가 낸다. #428의 `withdraw_account()`는 함수 첫머리에서 먼저 검사한다.
- 그래서 다른 표의 탈퇴 트리거가 `REPEATABLE READ`를 거절하는지 메시지로 보는 기존 시험 셋(`ProfileImageTriggerIntegrationTest`, `SavedArtistWithdrawalTriggerIntegrationTest`, `AudioUrlIssuancesSchemaIntegrationTest`)은 끄는 트리거 목록에 이 트리거를 더한다. 더하지 않으면 앞 둘은 메시지가 달라 실패하고, 뒤 하나는 이 트리거의 메시지로 통과해 자기 트리거를 확인하지 못한다. 이름을 뒤로 돌리는 안은 V29·V31의 이름 규칙(`trg_users_erase_<표>_on_withdrawal`)을 깨고, 그 뒤에 붙는 트리거가 생기면 같은 일이 되풀이되므로 쓰지 않는다.
- 롤백: 표와 함수·트리거를 지우면 되돌아간다. 다만 희망 항목 데이터가 사라지므로, 배포 뒤 되돌릴 때는 표를 남기고 앱만 되돌린다(10의 롤백과 같은 방식). 정확한 순서는 PR 설명에 적는다.

### SQL 스케치

```sql
-- 목록(정렬은 앱이 VerificationType 선언 순서로)
SELECT verification_type, wished_at FROM evidence_verification_wishes WHERE artist_id = :artistId;

-- 저장(같은 트랜잭션에서 SET LOCAL lock_timeout = '3s', ArtistWriteAccess.require 다음)
INSERT INTO evidence_verification_wishes (artist_id, verification_type, wished_at)
VALUES (:artistId, :verificationType, :wishedAt)
ON CONFLICT (artist_id, verification_type) DO NOTHING;

-- 삭제(같은 트랜잭션에서 SET LOCAL lock_timeout = '3s' 다음)
DELETE FROM evidence_verification_wishes WHERE artist_id = :artistId AND verification_type = :verificationType;

-- 운영자의 항목별 삭제(로그인할 수 없는 아티스트의 삭제 요구, 계약 21 §4). 항목마다 자동 커밋 한 문장
SET lock_timeout = '3s';
DELETE FROM evidence_verification_wishes WHERE artist_id = '<아티스트 UUID>' AND verification_type = '<항목>';
```

### 바뀌는 파일

| 파일 | 내용 |
|---|---|
| `db/migration/V38__create_evidence_verification_wishes.sql` | 새 표, 트리거 셋, `withdraw_account()` 재정의(#428이 먼저 머지됨. V36 본문에 이미 탈퇴 분기의 삭제 한 줄만 더함, 9번 "남은 행 정리") |
| `verification/evidence/wish/**` | 컨트롤러, 응답, 서비스, 표 접근 |
| `RequestBudget`, `config/user-request-limit.properties` | `EVIDENCE_VERIFICATION_WISH(MEMORY_FALLBACK)`, 10건·`PT30S`. 예산을 나열하는 테스트 고정값(`UserRequestLimitPropertiesTest`, `RedisFixture`)도 같은 자리에 더한다 |
| `ErrorCode` | `INVALID_VERIFICATION_TYPE`(400, "증빙 확인 항목 값이 올바르지 않습니다."), `EVIDENCE_VERIFICATION_WISH_BUSY`(503). 다른 사람 파일, PR 특이사항 |
| `SecurityConfig` | `EVIDENCE_VERIFICATION_WISH_ENDPOINTS`와 `hasRole("ARTIST")` 규칙. 다른 사람 파일, PR 특이사항 |
| `EvidenceVerificationDisplayOnlyScanTest` | 마이그레이션 예외(이름 끝 `__create_evidence_verification_wishes.sql`. #428의 `V36__account_withdrawal.sql` 예외와 함께 둔다), 하위 패키지 규칙(계약 21 §10) |
| `ProfileImageTriggerIntegrationTest`, `SavedArtistWithdrawalTriggerIntegrationTest`, `AudioUrlIssuancesSchemaIntegrationTest` | `REPEATABLE READ` 탈퇴 시험이 끄는 트리거 목록에 V38 트리거를 더한다(위 V38 주석). 세 파일 모두 김동엽이 만들었다 |
| `OpenApiDocsIntegrationTest` | operation 수(공개 API 밖 +3), 응답 상태·`401`·오류 `code` 표에 세 행씩, 태그 |
| `UserRequestLimitCoverageIntegrationTest` | 저장·삭제 핸들러의 `EVIDENCE_VERIFICATION_WISH` |
| `lombok-style-files.txt` | 새 `src/main` 파일 |
| `docs/api/00_conventions.md` §10.1 | 태그 이름(머지 직전) |
| [01](../../api/01_trust_profile.md) §4.3, [10](./10_evidence_verification_records.md), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), 이 폴더의 결정 색인과 README | 이 커밋 |

### 원칙을 지키는 테스트

시험 이름은 계약 21 §10의 표 "대상" 칸이다.

| 원칙 | 장치 | 시험 |
|---|---|---|
| 희망만으로 Trust Profile·배지가 바뀌지 않는다 | `VerificationSource`가 아님, 기록 표와 연결 없음 | Trust Profile 응답, 기록과 함께, source |
| 희망 항목과 기록은 서로의 표를 모른다 | 하위 패키지 스캔 | 스캔 |
| 기록 두 표에는 앱 쓰기가 없다 | `wish` 밖 쓰기 문장 스캔 | 스캔 |
| 받는 값은 셋뿐이다 | 앱 검사, DB CHECK, V12와 대조 | 받지 않는 값, 값 제약, 값 집합 |
| 같은 항목은 한 행이다 | 기본 키, `ON CONFLICT DO NOTHING`, `READ COMMITTED` | 동시 저장(같은 항목), 기본 키, 멱등 |
| 행은 `ACTIVE` ARTIST에게만 생긴다 | 앱 확인, 삽입 가드, 키 고정(새 조합은 INSERT로만 생긴다) | 삽입 가드, 키 고정, 저장과 정지 겹침, 운영자 SQL과 탈퇴 겹침 |
| 탈퇴하면 같은 트랜잭션에서 지운다 | 계정 상태 트리거, `READ COMMITTED` 검사 | 탈퇴 파기, 격리 수준, 저장과 탈퇴 겹침, 삭제와 탈퇴 겹침 |
| DB 함수는 세션의 search_path·임시 표에 기대지 않는다 | `SET search_path` 고정, `TG_TABLE_SCHEMA` 한정 | 삽입 가드·탈퇴 파기의 임시 표 경우 |
| 누가 무엇을 희망했는지 로그에 남지 않는다 | 경로 패턴, WARN은 SQLSTATE만 | 운영 관측 |
| 인덱스 없이 찾지 않는다 | 기본 키 | 인덱스 |

---

## API 계약 검토 (2026-12-12, api-and-interface-design)

계약 21을 `api-and-interface-design` 스킬의 점검 목록으로 검토했다.

| 관점 | 결과 |
|---|---|
| 입력·출력 타입 | 입력은 경로의 `verificationType` 하나(세 값 enum, 대소문자 구분)이고 본문이 없다. 출력은 조회의 `{items: [{verificationType, wishedAt}]}` 하나다. 서버가 정하는 값(`wishedAt`)만 출력에 있다 |
| 오류 형식 | 모든 오류가 ADR-007의 `{code, message}`다. 새 `code`는 `INVALID_VERIFICATION_TYPE`(400)과 `EVIDENCE_VERIFICATION_WISH_BUSY`(503) 둘이다. 앞의 것은 00 §8의 "경로 값의 형식 오류"(`INVALID_{대상}`, 예: 18의 `INVALID_ARTIST_ID`)를 따르고, 뒤의 것은 18의 `SAVED_ARTIST_BUSY`와 같은 이름 규칙·문구다. 모르는 값을 `404`로 하지 않는다. 경로 값은 정해진 값 목록이고, 아는 값의 없는 행 삭제는 `204`라서 `404`가 뜻을 둘로 나눈다 |
| 경계 검증 | 컨트롤러가 경로 값을 검사하고, 값이 틀린 요청은 DB에 가지 않는다. DB CHECK와 삽입 가드는 운영자 SQL까지 막는 두 번째 방어선이다. 내부 메서드 사이에서는 다시 검사하지 않는다 |
| 페이지 | 나누지 않는다. 기본 키가 `(artist_id, verification_type)`이라 아티스트당 행 수가 받는 값의 수(지금 3)를 넘지 못한다(00 §5). 목록을 객체로 감싸 두어 필드를 더하는 변경은 깨지지 않는다 |
| 멱등과 중복 | 저장·삭제는 자연 멱등이라 멱등 키가 없다. 같은 항목의 동시 저장은 기본 키가 승자를 고르고(`ON CONFLICT DO NOTHING`), 뒤 요청은 앞 커밋을 기다린 뒤(잠금 하나에 최대 3초) `204`다. 응답을 못 받은 요청은 자동으로 다시 보내지 않는다. 다른 기기의 삭제 뒤에 늦게 다시 보낸 저장이 행을 되살리기 때문이다(계약 21 §9, 설계 리뷰 지적) |
| 관찰 가능한 동작(Hyrum) | 약속하는 것: 항목 순서(01 §4.3 순서), 다시 저장해도 `wishedAt` 유지, 처음 저장과 다시 저장의 응답 구분 없음, `400` 메시지에 받은 값 없음, `503`에 `Retry-After` 없음. 약속하지 않는 것: 같은 항목의 저장과 삭제가 겹칠 때의 결과(화면은 차례로 보낸다) |
| 반영한 지적 | (1) §8 `ACCESS_DENIED` 예시의 메시지를 실제 문구로 고쳤다. (2) §2.2에 `Cache-Control: no-store`와 객체로 감싼 이유를 본문에 적었다(시험에만 있었다). (3) §9에 응답을 못 받은 요청의 처리를 더했다. (4) 문서 정합성 검사 지적으로, 모르는 경로 값의 `400` code를 `VALIDATION_ERROR`에서 00 §8 규칙의 `INVALID_VERIFICATION_TYPE`으로 바꿨다 |

## 마이그레이션 검사 (2026-12-12, supabase-postgres-best-practices)

V38(설계 때 임시 번호 V40) 설계를 `supabase-postgres-best-practices` 규칙(schema, lock, security, data)과 병합 대상 마이그레이션(main, #428의 V35, 머지 때 V36)으로 검사했다. Postgres MCP(`postgres_readonly`)는 연결 실패로 쓰지 못했다(UNAVAILABLE). 기존 스키마는 마이그레이션 파일로 대조했고, 실제 동작은 구현 때 Testcontainers 시험(계약 21 §10)이 확인한다.

| 관점 | 결과 |
|---|---|
| 자료형 | `artist_id UUID`(`users.id`와 같다), `wished_at TIMESTAMPTZ`. `verification_type`은 규칙이 권하는 `text` 대신 V12의 같은 열과 같은 `VARCHAR(32)` + CHECK다. 값 집합 일치 시험이 두 CHECK를 대조하고, CHECK가 길이보다 좁게 막으므로 저장·성능 차이가 없다 |
| 기본 키 | 자연 키 `(artist_id, verification_type)`. 행 식별자를 밖에 내보내지 않아 대체 키가 필요 없다. `artist_id`가 무작위 UUID라 삽입 위치가 흩어지지만 아티스트당 3행 이하라 영향이 없다 |
| FK 인덱스 | 기본 키가 `artist_id`로 시작해 FK 검사, 조회, 삭제, 탈퇴 파기를 덮는다. 계약 21 §10 "인덱스" 시험이 `Seq Scan`이 없음을 확인한다 |
| 이름 | 모두 소문자이고 63바이트 안이다 |
| 마이그레이션 잠금 | `REFERENCES users`와 `CREATE TRIGGER … ON users`가 `users`에 `SHARE ROW EXCLUSIVE` 잠금을 건다. `lock_timeout = '3s'`로 잠금 대기열을 오래 막지 않고 실패한다(V35와 같다). 표를 다시 쓰거나 기존 데이터를 바꾸지 않는다 |
| 교착 | 모든 쓰기가 `users` 행 → 희망 항목 행 순서로 잠근다(저장: `FOR SHARE` → INSERT, 탈퇴: `users` 행 → 트리거의 DELETE). 삭제 API와 운영자 삭제는 행 하나만 잠근다. 잠금 순서가 하나라 고리가 생기지 않는다 |
| 트랜잭션 길이 | 외부 호출 없이 문장 2~3개다. 잠금 하나에 3초 상한이 있다 |
| 확인 후 삽입 경쟁 | `INSERT … ON CONFLICT DO NOTHING` 한 문장이라 경쟁이 없다 |
| 보안 | 트리거 함수는 `SECURITY INVOKER`이고 `search_path`를 고정한다. 표는 `TG_TABLE_SCHEMA`로 한정하고 값은 `USING`으로 넘겨 주입 길이 없다. 새 권한(GRANT)이 없다. RLS는 쓰지 않는다. 이 저장소는 앱이 `sub`로 거르고, 계약 21 §10 "본인만" 시험이 확인한다 |
| 트리거 순서 | PostgreSQL 18 문서 37.1(Context7): 같은 사건의 트리거는 이름의 알파벳 순서로 돈다. V38 트리거는 `users`의 `AFTER UPDATE OF status` 트리거(V11·V25·V29·V31·V38) 가운데 이름이 가장 앞이다 |
| #428 대조(반영한 지적) | #428의 `withdraw_account()`는 이미 탈퇴한 계정에 다시 부르면 상태 트리거 표(V11·V25·V29·V31)의 남은 행도 지운다. 이 표가 빠져 있어 9번 "남은 행 정리"와 "넘기는 것" (4)를 더했다 |
| 롤백 | 배포 뒤에는 표를 남기고 앱만 되돌린다(10과 같다). 배포 전이면 트리거, 함수, 표 순서로 지운다 |

## 외부 API 검토

public-api-scout를 생략했다. 1단계는 외부 데이터나 서비스를 쓰지 않는다(아티스트가 고른 항목만 저장한다). 사업자등록 상태조회(국세청) API는 10의 10번이 이미 검토해 NSU-145의 후보로 남겼다.

## SSOT 반영 (v1.36 초안에 반영, 팀 Human Confirm 전)

2026-12-12 지휘 세션이 아래 문장을 요구사항 SSOT v1.36 초안(`TRUST-142` 아래 "v1.36 변경" 문단, `AUTH-162` 5항)과 용어집(검증 절 끝)에 넣었다.

- `TRUST-142` 아래에 더한다: "아티스트는 마이페이지에서 증빙 확인 희망 항목을 저장하고 지울 수 있다. 희망 항목은 Verification이 아니며 Trust Profile과 확인 배지에 쓰지 않는다. 서류 접수와 운영자 확인 절차는 따로 정하기 전까지 없다(NSU-145)."
- `AUTH-162` 5항(파기 시점)의 파기 대상 목록에 "증빙 확인 희망 항목"을 더한다. 희망 항목은 탈퇴 트랜잭션 안에서 DB 트리거가 지운다(이 ADR 9번). v1.33의 공연 영상 링크와 같은 방식이다.
- 기능이 더해지므로 minor 리비전이다(SSOT 0.4절). 번호와 변경 이력 행은 지휘 세션이 정한다.

## Consequences

- 아티스트의 희망 항목이 기기와 브라우저를 바꿔도 남는다. 브라우저에 저장했던 값은 옮기지 않는다(계약 21 §9).
- `users`에 탈퇴 트리거가 하나 더 생긴다(V11·V25·V29·V31·V38). 탈퇴 UPDATE가 DELETE 한 문장을 더 실행한다.
- `verification.evidence` 모듈에 처음으로 앱 쓰기 코드가 생긴다. 하위 패키지 `wish`에만 있고, 기록 두 표의 "앱 쓰기 없음" 규칙은 스캔으로 지킨다.
- 받아들인 위험:
  - 희망 항목을 저장해도 처리하는 사람이 없다. 화면 문구로 알린다(13번).
  - 저장 버튼 하나가 요청 최대 3개로 나뉜다. 중간에 실패하면 일부만 바뀌고, 화면이 다시 조회해 실제 상태를 보인다.
  - 같은 항목의 저장과 삭제가 겹치면 삭제가 `204`여도 저장이 남을 수 있다(18과 같다). 화면이 같은 항목의 요청을 차례로 보낸다.
  - 정지된 아티스트도 만료 전 토큰(최대 30분)으로 목록을 볼 수 있다(01·09·18과 같다).
  - 확인된 항목의 희망이 남을 수 있다(4번). 다음 단계가 처리 규칙을 정한다.
  - 배포 nginx 접근 로그에 경로의 항목 값이 남는다. 그 줄과 같은 요청 ID의 앱 로그에는 계정 식별자가 없어, 누가 희망했는지는 로그로 이어지지 않는다(logging/00 Decision 7 경계, 18과 같다).

## 넘기는 것

| 대상 | 넘기는 내용 |
|---|---|
| NSU-167(강석윤 님, PR #428) | (1) [authentication/02](../authentication/02_account_withdrawal.md) D4 표에 행 추가: "`evidence_verification_wishes` \| V38 트리거가 상태 전환 때 그 아티스트의 행을 지운다([ADR artist_trust_architecture/11](../artist_trust_architecture/11_evidence_verification_wishes.md))." (2) runbook `account_withdrawal.md`의 확인 조회에 `('evidence_verification_wishes', (SELECT count(*) FROM evidence_verification_wishes WHERE artist_id = t.id))` 행 추가. (3) 탈퇴 절차 시험의 세 곳에 이 표 추가: `AccountWithdrawalProcedureIntegrationTest`의 `erasedRows`(`artist_id` 묶음), `AccountWithdrawalIntegrationTestBase.seededArtist`의 희망 항목 한 행(`erasedRows`는 표마다 지울 행이 있어야 한다), 같은 기반 클래스 `@AfterEach`의 지울 표 목록. (4) `withdraw_account()`의 이미 탈퇴 분기에 이 표의 삭제 한 줄, 같은 시험의 "상태 트리거가 돌지 않고 탈퇴 상태가 된 계정" 시험에 이 표의 트리거와 행(9번 "남은 행 정리"). 두 PR 중 늦게 머지하는 쪽이 (2), (3), (4)를 더한다. (2)를 먼저 넣으면 아직 없는 표 때문에 runbook의 확인 쿼리 전체가 `42P01`로 실패하기 때문이다(설계 리뷰 지적). 머지한 뒤 병합 기준의 스키마에서 그 runbook 확인 쿼리 전체가 실행되는지 확인한다. #428이 먼저 머지되어(2026-12-12) 이 PR이 (1)~(4)를 모두 더했다. (1)도 강석윤 님과 합의해(2026-12-12 #dev) 이 PR에서 고쳤다. 모두 다른 사람 파일과 함수라 PR 특이사항에 적는다. 확인 조회 전체는 `AccountWithdrawalRunbookTest`가 병합 기준 스키마에서 돌린다 |
| SSOT | 위 "SSOT 반영"의 문장. 지휘 세션이 올린다 |
| 용어집(CONTEXT) | "증빙 확인 희망 항목: 아티스트가 운영자의 증빙 확인을 받고 싶다고 표시해 둔 항목(사업자등록, 실연 참여, 공식 발매·공연 활동 중). 표시일 뿐 접수나 Verification이 아니며 Trust Profile과 확인 배지에 쓰지 않는다. 지금은 처리 절차가 없다. _Avoid_: 검증 신청, 인증 요청, 검토 접수, 서류 제출" |
| NSU-165(처리방침) | 처리 항목 표에 "증빙 확인 희망 항목(사업자등록, 실연 참여, 공식 발매·공연 활동 중 고른 항목)과 저장 시각 / 아티스트가 표시한 항목을 기기와 상관없이 보여 주기 / 아티스트가 지우거나 탈퇴할 때까지(탈퇴하면 바로 파기)" 행을 더한다 |
| 이성범 님(프론트) | 연결 요청(계약 21 §9)과 `signup-terms.js` 개인정보 수집·이용 표의 같은 행. 약관 글자가 바뀌면 `privacy` 버전이 오르므로 서버의 `SIGNUP_REQUIRED_TERMS`와 같은 배포로 낸다(runbook demo_deployment S4)(보유 기간은 그 표의 방식대로 "아티스트가 지우거나 탈퇴하면 바로 지웁니다. 그 밖에는 `<초기화 날짜>`까지"). 초안은 지휘 세션 작업 폴더의 `frontend-request.md`다 |
| 시연 초기화 runbook(이 PR에서 더함) | [demo_reset](../../runbook/demo_reset.md) "창구로 받은 탈퇴 요청"에 이 표의 0건 확인과 이미 탈퇴한 계정의 남은 행 삭제, 그 3단계에 트리거 문장. 표가 포함된 배포에서만 적용한다고 적었다. #428의 탈퇴 기능이 배포되기 전에도 창구 탈퇴에 적용된다(PR 리뷰 지적) |
| 시연 문서(이 PR에서 더함) | [demo_environment/00](../demo_environment/00_demo_signup_screen_and_notices.md) 부록 A `privacy` 처리 항목 표의 같은 행(보유 기간은 위 `signup-terms.js`와 같은 문장). 강석윤 님 파일이지만 작은 수정은 우리 PR에서 직접 고친다(2026-12-15까지 사용자 지시, 강석윤 님 합의). PR 특이사항(다른 사람 파일)에 적는다 |
| NSU-145(이슈에 남는 일) | 13번의 "서류를 받기 전에 갖출 것"과 범위 밖 항목 |

## 머지 직전 할 일

| # | 할 일 | 상태 |
|---|---|---|
| 1 | 마이그레이션 번호는 지휘 세션이 정한 V38이다(2026-12-12, #428 머지 뒤 #437 V37 다음). 시험은 번호가 아니라 설명(`create_evidence_verification_wishes`)으로 파일을 찾는다 | 함 |
| 2 | 계약 번호는 21로 확정했다(지휘 세션, 2026-12-12) | 함 |
| 3 | `OpenApiDocsIntegrationTest`의 operation 수를 병합 기준 + 3으로, 상태 표에 세 행을 맞춘다 | 함(#428 병합 기준 58 + 3 = 61). 뒤에 머지되는 PR이 있으면 다시 맞춘다 |
| 4 | 00 §10.1 태그 목록에 `증빙 확인 희망 항목`을 더한다(공유 파일, 줄 추가만) | 함 |
| 5 | `RequestBudget`·설정·테스트 고정값을 다른 PR도 고치면 늦게 머지하는 쪽이 모든 상수를 남긴다 | 함(#428의 `WITHDRAWAL`과 함께 남김) |
| 6 | #428과 겹치는 곳(`EvidenceVerificationDisplayOnlyScanTest`의 마이그레이션 예외, user_request_limit/00 표와 근거 줄, 10, 01)은 `origin/main`을 merge해 양쪽을 남긴다(rebase 아님). 스캔 예외에는 V12, #428의 V36(설계 때 V35), 이 PR의 마이그레이션이 모두 남는다. `withdraw_account()`를 다시 정의했으므로 V36을 허용하는 다른 스캔(`ExternalAccountDisplayOnlyScanTest`)에도 이 PR의 마이그레이션을 더했다(9번) | 함 |
| 7 | #428이 먼저 머지됐으면 병합 기준의 `withdraw_account()`로 탈퇴해도 행이 지워지는 시험을 돌리고, "넘기는 것" (2) runbook 확인 조회와 (3)의 세 곳에 이 표를 더한다. `withdraw_account()`를 다시 정의해 이미 탈퇴 분기에 이 표의 삭제를 더하고, 남은 행 시험에 이 표의 트리거와 행을 더한다("넘기는 것" (3)·(4), 9번) | 함 |
| 8 | PR 특이사항: `users` 표에 탈퇴 트리거 추가, `ErrorCode`·`SecurityConfig`·`demo_environment/00` 부록 A(다른 사람 파일), (#428이 먼저 머지됐으면) `withdraw_account()` 재정의, 탈퇴 절차 시험, runbook 확인 조회, 외부 계정 스캔 시험(다른 사람 함수·파일), 알려진 한계(처리 절차 없음) | 함(PR 본문) |
| 9 | [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md) 표와 5번에 `EVIDENCE_VERIFICATION_WISH` | 함(설계 커밋) |
| 10 | 병합 기준에 `users`의 `AFTER UPDATE OF status` 트리거를 끄고 `REPEATABLE READ` 메시지를 보는 시험이 새로 생겼으면, 그 시험의 끄는 목록에도 V38 트리거를 더한다(V38 주석) | 확인함(#428 병합 기준에 새 시험 없음. #428의 남은 행 시험은 함수의 다시 부르기를 보며 이 PR 트리거를 목록에 더했다) |

## 뺀 것

| 뺀 것 | 이유 |
|---|---|
| 서류 받기(메일·업로드), 운영자 확인 절차, 관리자 화면, 알림 | 1번(범위 A) |
| 처리 상태 열 | 3번 |
| 행사 관계자 항목, 작업물 이용 권리, 외부 채널 증빙, `IDENTITY`·`EXTERNAL_ACCOUNT`·`COPYRIGHT` | 2번 |
| 확인 배지 기준 변경 | external_links/00 5-2번과 10의 12번 그대로다 |
| 이미 확인된 항목의 거절 | 4번 |
| 전체 집합 `PUT`, 프로필에 넣기 | 5번 |
| 한 항목만 묻는 조회, 페이지네이션 | 목록이 최대 3개다 |
| 멱등 키(`Idempotency-Key`) | `PUT`·`DELETE`가 멱등이다 |
| 브라우저 값 옮기기 | 브라우저 값은 계정에 묶이지 않았고, 한 칸이 두 항목으로 나뉘어 옮길 값을 정할 수 없다(계약 21 §9) |
| 실명 본인확인 요구 | 7번 |
| 메모, 사업자등록번호 입력 | 서류 없이 받는 개인정보를 늘린다(`SEC-120`). 서류를 받는 단계가 정한다 |
| 개수 상한 | CHECK 세 값과 기본 키로 행이 셋을 넘지 않는다 |
| 추가 인덱스 | 기본 키가 `artist_id`로 시작한다 |
| 탈퇴 트리거의 사전 잠금, advisory lock | 9번(행마다 주인이 한 명), 같은 항목의 동시 저장은 기본 키가 하나로 만든다 |
| 정지할 때 행 삭제 | `AUTH-162` |
| 운영자 삭제 runbook | 숨은 행이 없어 아티스트가 API로 모두 지운다. 로그인할 수 없는 경우의 한 문장은 계약 21 §4에 둔다 |

## 재사용한 것

| 재사용 | 쓰는 곳 |
|---|---|
| `ArtistWriteAccess.require` | 저장의 `ACTIVE` ARTIST 확인(`FOR SHARE`, `403`) |
| `VerificationType` | 항목 값과 응답 순서 |
| `UserRequestLimit`·`RequestBudget` | 요청 한도 |
| `DemoWriteFilter` | 시연 쓰기 차단(바꾸지 않음) |
| V31의 트리거 모양(삽입 가드, 탈퇴 트리거, search_path 고정) | V38 |
| `SavedArtists`의 `55P03`·`40P01` → `503` 변환, `SavedArtistTable.limitLockWait` | 서비스와 표 접근 |
| `SavedArtistResponse`의 시각 문자열(+09:00, 초) | `wishedAt` |
| `EvidenceVerificationDisplayOnlyScanTest` 방식 | 하위 패키지 규칙 |
| `StatementCountingConfiguration` | 필요하면 조회 문장 수 확인 |

재사용하지 않은 것:

- `AccountWriteAccess.requireActive`: `ACTIVE`만 확인하고 역할은 돌려줄 뿐 ARTIST인지 검사하지 않는다. 저장은 ARTIST만 하므로 역할까지 같은 잠금 안에서 보는 `ArtistWriteAccess.require`를 쓴다.
- `EvidenceVerificationSource`: 희망 항목은 Trust Profile의 source가 되면 안 된다(10번).
- `PageResponse`: 목록이 최대 3개라 페이지가 없다.
