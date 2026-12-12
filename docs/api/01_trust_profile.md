# Trust Profile 조회 API

아티스트 1명의 Trust Profile(Verification, Artist Reliability, 근거 집계, Risk Signal, Activity Freshness)을 조회한다. 추천 결과에 넣을 여러 명의 Trust Profile은 HTTP가 아닌 내부 일괄 조회 계약(§7)으로 조합한다.

- 구현 이슈: NSU-70, NSU-105(`verifications`의 `IDENTITY`), NSU-33(`verifications`의 `BUSINESS_REGISTRATION`·`PERFORMANCE_PARTICIPATION`·`OFFICIAL_ACTIVITY`)
- 요구사항: SSOT `TRUST-149`~`TRUST-154` (현재 리비전 v1.14에서 확인, 2026-11-22 v1.23 초안·최종 승인 v1.17.1에서 다시 확인). 증빙 확인 기록 세 항목은 `TRUST-142`·`ADMIN-095`·`AUDIT-099`의 v1.24 초안(팀 확인 전)에 기댄다. `IDENTITY` 항목은 `TRUST-142`(v1.18 초안 ③, 팀 확인 전)에 기댄다(2026-11-07, 확인한 현재 리비전 v1.19 초안·최종 승인 v1.17.1)
  - v1.4(2026-10-04 승인): MVP의 "근거 부족 · 관측 0건" 표시(`TRUST-149`), 위험 신호 정책(`TRUST-150`), 신뢰 정보를 순위에 쓰지 않는 원칙(`TRUST-153`)
  - v1.9(2026-10-07 승인): 추천 순위 기준이 음악 유사도로 바뀌었다(`TRUST-153`). 신뢰 정보를 순위에 쓰지 않는 원칙은 그대로다
- 정책: `reliability-v1` — [04 D09·D39·D41·D44](../adr/artist_trust_architecture/04_final_policy_decisions.md), [05 §13](../adr/artist_trust_architecture/05_trust_event_catalog.md), [06 §10·§18](../adr/artist_trust_architecture/06_database_and_implementation_roadmap.md)
- 공통 규칙: [00_conventions.md](./00_conventions.md)

---

## 1. 엔드포인트

```http
GET /api/v1/artists/{artistId}/trust-profile
Authorization: Bearer {accessToken}
```

| 파라미터 | 위치 | 타입 | 설명 |
|---|---|---|---|
| `artistId` | path | UUID 문자열 | `role = ARTIST`인 사용자의 `users.id` |

요청 본문과 쿼리 파라미터는 없다. 조회 전용이며 페이지네이션하지 않는다.

- `artistId`는 정규형 UUID(8-4-4-4-12자리, 대소문자 구분 없음)만 받는다. `1-2-3-4-5` 같은 축약형은 `400 INVALID_ARTIST_ID`다.
- 응답의 `artistId`는 소문자로 낸다(00 §6).

## 2. 호출 주체와 공개 범위

호출 주체와 관계없이 응답 스키마는 하나다. 공개하지 않는 정보는 공개 DTO와 공개 enum에 정의하지 않는다(§5).

| 호출 주체 | 허용 |
|---|---|
| `EVENT_PARTNER` | 모든 아티스트 |
| `ARTIST` | 토큰의 `sub`와 `artistId`가 같을 때만 |
| 미인증 | 불가 |
| 관리자 | 이 API의 대상이 아니다. 관리자 기능은 별도 Admin 시스템의 계약으로 정한다(SSOT `ADMIN-094`, NSU-80) |

## 3. 응답 상태

검사 순서는 `401` → `400` → `403` → `404` → `200`이다. `403`은 대상 사용자를 조회하기 전에 결정하므로 다른 아티스트의 존재 여부를 드러내지 않는다.

| 상황 | HTTP | `code` |
|---|---|---|
| 토큰 없음·만료·서명 오류 | 401 | `AUTHENTICATION_REQUIRED` |
| `artistId`가 UUID 형식이 아님 | 400 | `INVALID_ARTIST_ID` |
| `ARTIST`가 자기 것이 아닌 `artistId`를 요청 | 403 | `ACCESS_DENIED` |
| `EVENT_PARTNER` 호출이고 대상이 다음 중 하나: 존재하지 않음, `role = EVENT_PARTNER`, `status = WITHDRAWN`, `status = SUSPENDED` | 404 | `ARTIST_NOT_FOUND` |
| `EVENT_PARTNER` 호출이고 대상이 `status = ACTIVE`인 `ARTIST` | 200 | — |
| `ARTIST` 본인 호출(탈퇴한 계정의 토큰은 인증에서 `401`) | 200 | — |
| 서버 오류 | 500 | `INTERNAL_SERVER_ERROR` |

- 정지·탈퇴·역할 차이를 모두 `404`로 응답해, 이 API로 계정 제재 여부나 사용자 역할을 알아낼 수 없게 한다. 계정 제재는 Risk Signal이 아니며 추천에서는 Eligibility로 처리한다(04 D41).
- 본인이 `SUSPENDED`일 때 로그인할 수 있는지는 Auth/User 도메인이 정한다. 이 API는 토큰이 유효하면 본인 조회를 허용한다.
- `ARTIST` 본인 호출은 대상 사용자를 조회하지 않는다. 토큰의 `sub`가 곧 대상이기 때문이다.

## 4. 응답 본문 (200)

### 4.1 스키마

| 필드 | 타입 | 설명 |
|---|---|---|
| `artistId` | UUID 문자열 | 요청한 `artistId` |
| `policyVersion` | 문자열 | 계산에 쓴 정책 버전. 현재 `reliability-v1` |
| `verifications` | 배열 | 확인이 끝난 Verification 항목 (§4.3) |
| `reliability.confidenceLevel` | enum | `LOW` / `MEDIUM` / `HIGH` |
| `reliability.observationCount` | 정수 ≥ 0 | 관측 건수 n |
| `reliability.ratePercent` | 정수 0~100 \| `null` | Artist Reliability × 100을 반올림한 값. `LOW`이면 `null` |
| `evidence.observations.completedCount` | 정수 ≥ 0 | 정상 완료 |
| `evidence.observations.artistCancellations.noticeAtLeast7DaysCount` | 정수 ≥ 0 | 공연 7일 이상 전에 통보한 아티스트 귀책 취소 |
| `evidence.observations.artistCancellations.notice24HoursTo7DaysCount` | 정수 ≥ 0 | 24시간 이상 7일 미만 전 통보 |
| `evidence.observations.artistCancellations.noticeUnder24HoursCount` | 정수 ≥ 0 | 24시간 미만 전 통보 |
| `evidence.observations.noShowCount` | 정수 ≥ 0 | 아티스트 귀책 노쇼 |
| `evidence.exclusions` | 배열 | 계산에서 제외한 결과의 조합별 건수 (§4.4) |
| `riskSignals` | 배열 | 활성 Risk Signal (§4.5) |
| `activityFreshness.lastPerformedMonth` | `YYYY-MM` \| `null` | 가장 최근 정상 완료 공연의 예정 시작 월 |
| `activityFreshness.completedCountLast12Months` | 정수 ≥ 0 | 직전 12개월의 정상 완료 공연 수 |

### 4.2 불변식

테스트는 아래 불변식을 기준으로 쓴다.

1. `confidenceLevel = LOW` ⇔ `ratePercent = null`.
2. `confidenceLevel`은 `observationCount`로 정한다. `reliability-v1`: n ≤ 3이면 `LOW`, 4 ≤ n ≤ 9이면 `MEDIUM`, n ≥ 10이면 `HIGH`. 경계값은 정책값이며 `policyVersion`이 가리킨다.
3. `observationCount` = `completedCount` + 세 가지 `artistCancellations` 값의 합 + `noShowCount`.
4. `ratePercent`는 04 §9의 Reliability `R`(`α₀ = β₀ = 1`, `γ = 0.95`, 관측 순서는 04 D43)을 `round(R × 100)`(0.5는 올림)한 값이다. 소수점 이하는 내보내지 않는다.
5. 관측 내역(`observations`)은 전체 관측 기준이다. 최근 14건 창은 Risk Signal에만 쓴다.
6. 모든 배열은 항목이 없으면 `[]`다.
7. 필드는 생략하지 않는다. 값이 없으면 `null` 또는 `0`이다.
8. `verifications`에 `COPYRIGHT`가 있으면 `IDENTITY`도 있다. 등록정보 일치는 본인확인 이름으로만 생기기 때문이다([music_upload/01](../adr/music_upload/01_music_rights_verification.md) 본인확인 출처 안전장치 4). 조합할 때 `IDENTITY`가 없는 아티스트의 `COPYRIGHT`는 넣지 않는다(§7).

`ratePercent`의 뜻은 "관측(아티스트에게 성패가 달려 있었던 공연 결과) 중 이행한 비율의 추정치"다. 공연이 실제로 열릴 확률이 아니다. 화면에는 "아티스트 귀책 기준 이행률"로 표시하고 `evidence.exclusions`를 함께 표시한다. 정상 완료만 50회 이어지면 `R ≈ 0.996`이 되어 `100`이 될 수 있다.

### 4.3 `verifications`

```json
{ "type": "EXTERNAL_ACCOUNT", "provider": "YOUTUBE" }
```

| `type` | `provider` | 넣는 조건 |
|---|---|---|
| `IDENTITY` | `null` | 실명 본인확인을 마침(NSU-105). 확인했다는 사실만 넣고, 본인확인 정보와 출처는 내보내지 않는다(§5) |
| `EXTERNAL_ACCOUNT` | `YOUTUBE` / `SOUNDCLOUD` | 해당 외부 계정의 **제어권이 확인됨** |
| `COPYRIGHT` | `DEMO` / `COPYRIGHT_COMMISSION` | 저작권 등록부와 대조를 통과하고(`rights.isRegistrationMatched`) 권리 신고로 중단되지 않았고 삭제하지 않은 곡이 1개 이상([04 §1.1](./04_music.md#11-곡-응답-본문)). 뜻은 "본인확인 이름이 한국저작권위원회 등록부의 저작자·권리자 중 한 명의 이름과 같음"이다. 이름이 같은 다른 사람일 수 있고, 올린 음원이 그 저작물인지도 확인하지 않는다. 권리 보증만 한 곡은 넣지 않는다 |
| `BUSINESS_REGISTRATION` | `null` | 운영자가 사업자등록 사실을 확인해 남긴 증빙 확인 기록이 있음 |
| `PERFORMANCE_PARTICIPATION` | `null` | 운영자가 실연 참여 사실을 확인해 남긴 증빙 확인 기록이 있음 |
| `OFFICIAL_ACTIVITY` | `null` | 운영자가 공식 발매 또는 공연 활동 사실을 확인해 남긴 증빙 확인 기록이 있음 |

- 확인이 끝난 항목만 넣는다. 진행 중, 반려, 취소된 검증은 넣지 않는다.
- `IDENTITY`는 곡 업로드·PRIVATE 행사 열람·댓글 권한(`VERIFIED_ARTIST`)의 근거인 실명 본인확인을 EVENT_PARTNER에게 보여 준다. 요구사항은 SSOT `TRUST-142`(v1.18 초안 ③, 팀 확인 전)이고, `TRUST-152`에 따라 Artist Reliability에 더하지 않는다. 화면은 "실명 본인확인"으로 표시하고, "인증된 아티스트"로 쓰지 않는다(용어집). 2026-11-05에 추가했다([identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md)).
- 시연 서버의 `IDENTITY`는 테스트 본인확인이다. 테스트임은 항목마다 표시하지 않고 시연 환경 배너로 알린다. 테스트 본인확인은 시연 DB에만 있고 운영 DB로 옮기지 않는다([identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md)).
- NSU-105를 구현하기 전에는 본인확인 기록이 없어 `IDENTITY`가 나오지 않는다.
- `BUSINESS_REGISTRATION`·`PERFORMANCE_PARTICIPATION`·`OFFICIAL_ACTIVITY`는 증빙 확인 기록으로 넣는다([artist_trust_architecture/10](../adr/artist_trust_architecture/10_evidence_verification_records.md) D46, NSU-33). 기록과 취소는 운영자가 [runbook](../runbook/evidence_verification.md)으로 한다. 지금은 기록을 바꾸는 HTTP API가 없다(접수 창구는 NSU-145). 이 API는 기록을 읽기만 한다.
- 증빙 확인 기록은 표시 전용이다. 곡 업로드·`VERIFIED_ARTIST` 권한·추천 Eligibility의 근거가 아니다.
- 증빙 확인 기록은 취소하기 전까지 유효하다. 취소하면 다음 조회부터 빠지고, 취소 사실과 사유는 내보내지 않는다. 다시 넣으려면 운영자가 증빙을 다시 확인해 새로 기록한다.
- 증빙 접수 창구는 아직 없다(NSU-145). 그 전에는 시연 서버의 팀 계정에만 기록하므로 세 항목은 시연 데이터다. 시연 DB에만 있고 운영 DB로 옮기지 않는다.
- 아티스트가 마이페이지에서 저장하는 증빙 확인 희망 항목([21](./21_evidence_verification_wishes.md))은 접수나 Verification이 아니다. `verifications`에 넣지 않고 이 응답을 바꾸지 않는다([artist_trust_architecture/11](../adr/artist_trust_architecture/11_evidence_verification_wishes.md) D47).
- YouTube는 OAuth 연결이 제어권 확인이다. 연결하면 넣고, 해제하면 다음 조회부터 뺀다. Spotify 주소 연결은 넣지 않는다(아래 Spotify 항목). 연결한 계정과 작업물 링크는 [06 외부 계정 API](./06_external_accounts.md)(NSU-37·79)가 보여 주며, 그 조회 API는 `verifications`를 바꾸지 않는다. YouTube Music 아티스트 채널은 `YOUTUBE`로 표시한다.
- `SOUNDCLOUD`는 지금 나오지 않는다. SoundCloud 약관이 아티스트 전용 프로필에 API 사용을 금지해 SoundCloud 연결을 만들지 않았다([external_links/00](../adr/external_links/00_external_account_links.md) 13번). 값은 계약에 남긴다(enum 삭제는 깨지는 변경, 00 §3). 클라이언트는 이 값을 받아도 처리할 수 있어야 한다.
- 제어권 확인 기준과 한계(관리 권한만 있는 사람, 진짜 채널인지는 확인하지 못함)는 [external_links/00](../adr/external_links/00_external_account_links.md) 5번에 있다. 화면은 "채널 제어권 확인"으로 표시하고 "인증"이라고 쓰지 않는다. `EXTERNAL_ACCOUNT`만으로는 확인 배지를 켜지 않는다(같은 ADR 5-2번).
- `COPYRIGHT`는 곡의 권리 정보(04, NSU-89)로 계산한다. 2026-10-20 설계에서 권리 검증 단위가 Work에서 곡으로 바뀌었다([music_upload/01](../adr/music_upload/01_music_rights_verification.md)). 시연용 Mock 본인확인으로 받은 등록정보 일치도 들어간다. 이 일치는 시연 DB에만 있고 운영으로 옮기지 않는다(NSU-105).
- `COPYRIGHT`의 `provider`는 대조한 등록부다(04 §1.1 `rights.registrySource`). `DEMO`는 시연용 가상 등록부, `COPYRIGHT_COMMISSION`은 한국저작권위원회 등록부다(NSU-195 뒤). 두 등록부의 곡이 모두 있으면 `EXTERNAL_ACCOUNT`처럼 provider마다 한 항목이다. 화면은 `DEMO`를 "시연용 가상 등록부와 일치"로 표시한다. 본인확인은 기록마다 표시하지 않고 시연 배너로 알리지만(위), 등록부는 같은 시연 DB에 가상·실제 대조 결과가 함께 남을 수 있어 기록마다 알린다([music_upload/04](../adr/music_upload/04_music_upload_write_path.md) §9). 2026-12-02 NSU-89에서 `null`을 바꿨다. 서버는 그 전에 `COPYRIGHT`를 내지 않았지만, 웹 화면(`describeVerifications`)은 이미 `COPYRIGHT`를 `provider`와 상관없이 "등록부 저작자·권리자와 실명 일치"로 그린다. 그래서 화면을 `provider`로 가른다. 이 화면 변경은 NSU-89 PR이 아니라 프론트 담당에게 요청하고(2026-12-03 결정), 시연 서버에서 `music.registry.provider=DEMO`를 켜기 전에 반영한다. `COPYRIGHT_COMMISSION`은 그 이름 그대로, `DEMO`는 "시연용 가상 등록부와 일치", 모르는 값은 "저작권 등록부와 일치"이고 배지 색을 켜지 않는다. 다른 클라이언트도 모르는 `provider`를 실제 등록부로 표시하지 않는다.
- 화면은 한국저작권위원회 등록부(`provider = COPYRIGHT_COMMISSION`)의 `COPYRIGHT`를 "저작권 검증 완료"가 아니라 "등록부 저작자·권리자와 실명 일치"로 표시한다. `DEMO`의 표시는 위 항목대로다. 이름이 같은 다른 사람도 대조를 통과하고, 등록 저작자가 자기 등록번호를 남의 음원에 붙여도 통과하기 때문이다(2026-10-21 설계 리뷰 1·2차). SSOT `ADMIN-096`의 표시 문구는 v1.17에서 고친다.
- `COPYRIGHT`는 EVENT_PARTNER가 참고할 정보다. PRIVATE 행사 열람·댓글 권한(`VERIFIED_ARTIST`)의 근거가 아니다. 그 권한은 실명 본인확인(NSU-105)으로 정한다([music_upload/01](../adr/music_upload/01_music_rights_verification.md)).
- 제어권 확인 결과는 연결이 유지되는 동안 유효하다. 제어권을 자동으로 다시 확인하지 않는다(07 D45). 예외: YouTube 정책(30일 안에 갱신 또는 삭제) 때문에, 채널이 없어지거나 비공개가 되면, 또는 30일 동안 공개 채널임을 확인하지 못하면 연결을 지운다([external_links/00](../adr/external_links/00_external_account_links.md) 14번, [06 §11.1](./06_external_accounts.md)). 그러면 다음 조회부터 `EXTERNAL_ACCOUNT`가 빠진다.
- 연결을 해제하면 다음 조회부터 빠지고, 관리자가 검증을 취소하면 즉시 빠진다. 취소 사실과 사유는 내보내지 않는다. 다시 연결하면 OAuth로 다시 확인한 뒤에만 넣는다(07 D45).
- Spotify는 계정 연동은 허용하지만 Verification 항목이 아니다. Artist URL/ID 입력이나 Spotify 사용자 계정 OAuth는 아티스트 프로필 소유를 증명하지 않으므로(07 §7), 아티스트 프로필에 Spotify 링크를 보여 주고 EVENT_PARTNER가 직접 링크로 확인한다. 소유 확인 수단이 생기면 `provider`에 `SPOTIFY`를 추가한다(enum 값 추가는 non-breaking).
- 로그인용 간편가입(Google, Kakao, Naver)과 가입 필수 인증(이메일, 휴대폰)은 Verification 항목이 아니다.
- 정렬: 위 표의 순서, 같은 `type`끼리(`EXTERNAL_ACCOUNT`, `COPYRIGHT`)는 `provider` 사전순.
- 같은 (`type`, `provider`) 항목은 한 번만 넣는다. 예를 들어 확인된 YouTube 계정이 2개여도 `EXTERNAL_ACCOUNT`·`YOUTUBE`는 1개다.
- Verification은 표시만 하며 Reliability에 더하지 않는다(`TRUST-152`).

### 4.4 `evidence.exclusions`

```json
{ "outcomeType": "CANCELLED", "responsibleParty": "EVENT_PARTNER", "count": 1 }
```

| 필드 | 값 |
|---|---|
| `outcomeType` | `CANCELLED` / `NO_SHOW` |
| `responsibleParty` | `EVENT_PARTNER` / `MUTUAL` / `FORCE_MAJEURE` / `PLATFORM` / `OTHER` |
| `count` | 정수 ≥ 1 |

- 유효 revision이 관측이 아닌 결과(05 §13.2의 `NON_ARTIST_ATTRIBUTION`)를 `outcomeType × responsibleParty` 조합별로 센다. `count = 0`인 조합은 넣지 않는다.
- 이전 revision(`SUPERSEDED`)은 별도 공연이 아니므로 세지 않는다. 무효화(`VOIDED`)된 기록도 공연 결과가 아니므로 세지 않는다.
- 정렬: `outcomeType` 표 순서, 그다음 `responsibleParty` 표 순서.

### 4.5 `riskSignals`

```json
{
  "type": "RECENT_NO_SHOW",
  "count": 1,
  "windowObservationCount": 11,
  "lastOccurredMonth": "2026-08"
}
```

| 필드 | 설명 |
|---|---|
| `type` | `RECENT_NO_SHOW` / `LATE_ARTIST_CANCELLATION` / `REPEATED_ARTIST_CANCELLATION` |
| `count` | 창 안에서 조건에 맞는 사건 수. `REPEATED_ARTIST_CANCELLATION`이면 창 안의 아티스트 귀책 취소 수(≥ 2) |
| `windowObservationCount` | 실제 창 크기 `min(14, n)`. 화면 문구 "최근 관측 {windowObservationCount}건 중"에 쓴다 |
| `lastOccurredMonth` | 창 안에서 조건에 맞는 가장 최근 사건의 순서 기준 시각(노쇼: 공연 예정 시작, 취소: 통보 시각)을 `Asia/Seoul` 기준 `YYYY-MM`으로 |

- 활성 조건은 04 D41(최근 관측 14건 창)을 따른다. 활성 신호만 넣는다.
- 정렬: `lastOccurredMonth` 내림차순, 같으면 `type` 사전순.
- Risk Signal은 Reliability를 깎지 않는 경고다.
- enum 값은 추가될 수 있다(예: `TRUST-150`의 지각·무응답). 클라이언트는 모르는 `type`을 일반 경고로 표시한다.

### 4.6 `activityFreshness`

- 공연 결과 원장에서 유효 revision이 정상 완료(`COMPLETED`)인 공연만 센다.
- `lastPerformedMonth`: 가장 최근 정상 완료 공연의 예정 시작 시각, `Asia/Seoul` 기준 `YYYY-MM`. 없으면 `null`.
- `completedCountLast12Months`: 예정 시작 시각이 "조회 시각에서 `Asia/Seoul` 달력으로 12개월 전"보다 뒤이고 조회 시각 이하인 정상 완료 공연 수.
- 활동 여부를 판정하는 boolean은 두지 않는다. Activity Freshness는 Reliability·Risk Signal과 독립적인 중립 정보이며, 활동이 적다는 상태는 경고가 아니다(04 D44).

## 5. 공개하지 않는 정보

아래 정보는 공개 DTO와 공개 enum에 **정의하지 않는다**. 호출 주체별로 필드를 숨기는 방식을 쓰지 않는다. 관리자 조회는 별도 Admin API(NSU-80)에서 다룬다.

| 정보 | 이유 |
|---|---|
| `REPUTATION_MANIPULATION_SUSPECTED` | 관리자 전용 내부 신호(`TRUST-150`, 06 §16) |
| 계정 제재(`ACCOUNT_SANCTION`, Suspension) | Risk Signal이 아니라 Eligibility에서 처리 |
| 정당 사유 Reason Category(의료·가족 긴급 등)와 증빙 참조 | 민감정보(04 D17) |
| `performanceId`, `sourceDomain`, `sourceId`, 상대 EVENT_PARTNER 식별자 | 개별 공연·상대방 특정 방지 |
| 확정 출처(`ADMIN_DECISION` 등), 판정 시각, 개별 결과의 날짜 | 판정 과정은 Dispute 도메인 정보 |
| 진행 중·반려·취소된 Verification, 증빙 원본, 외부 계정 ID·URL | 검증이 아니거나 민감한 권리 문서(`ADMIN-096`) |
| 증빙 확인 기록의 확인 시각·운영자·취소 사유, 사업자등록번호 | 확인 과정은 운영 정보다. 사업자등록번호는 저장하지도 않는다(artist_trust_architecture/10 7번) |
| 실명 본인확인 정보(이름·생년월일·성별·휴대폰 번호·통신사·외국인 여부·CI·DI), 본인확인 시각, 본인확인 출처(지금은 `MOCK`·`SANDBOX`. `PRODUCTION`은 운영 단계 ADR에서 정한다) | 개인정보다. 테스트 본인확인임은 출처 대신 시연 환경 배너로 알린다([identity_verification/00](../adr/identity_verification/00_mvp_sandbox_identity_verification.md)) |
| Reliability 내부 값(`α`, `β`, 반올림 전 `R`) | 정책 변경 시 표시 계약이 흔들리지 않게 함 |

날짜는 월 단위까지만 내보낸다. 날짜를 내보내면 공연 일정과 대조해 특정 행사나 상대방을 추정할 수 있다.

## 6. 예시

### 6.1 MVP 응답

공연 결과가 생성되지 않는 MVP에서는 모든 아티스트가 이 형태로 응답한다(`TRUST-149`의 "근거 부족 · 관측 0건"). `verifications`만 아티스트마다 다를 수 있다.

```json
{
  "artistId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
  "policyVersion": "reliability-v1",
  "verifications": [],
  "reliability": {
    "confidenceLevel": "LOW",
    "observationCount": 0,
    "ratePercent": null
  },
  "evidence": {
    "observations": {
      "completedCount": 0,
      "artistCancellations": {
        "noticeAtLeast7DaysCount": 0,
        "notice24HoursTo7DaysCount": 0,
        "noticeUnder24HoursCount": 0
      },
      "noShowCount": 0
    },
    "exclusions": []
  },
  "riskSignals": [],
  "activityFreshness": {
    "lastPerformedMonth": null,
    "completedCountLast12Months": 0
  }
}
```

### 6.2 확신 수준 보통, 계산 제외 있음

정상 완료 4회, EVENT_PARTNER 귀책 취소 1건. `R = 0.847` → `85`.

```json
{
  "artistId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
  "policyVersion": "reliability-v1",
  "verifications": [
    { "type": "IDENTITY", "provider": null },
    { "type": "EXTERNAL_ACCOUNT", "provider": "YOUTUBE" },
    { "type": "COPYRIGHT", "provider": "DEMO" }
  ],
  "reliability": {
    "confidenceLevel": "MEDIUM",
    "observationCount": 4,
    "ratePercent": 85
  },
  "evidence": {
    "observations": {
      "completedCount": 4,
      "artistCancellations": {
        "noticeAtLeast7DaysCount": 0,
        "notice24HoursTo7DaysCount": 0,
        "noticeUnder24HoursCount": 0
      },
      "noShowCount": 0
    },
    "exclusions": [
      { "outcomeType": "CANCELLED", "responsibleParty": "EVENT_PARTNER", "count": 1 }
    ]
  },
  "riskSignals": [],
  "activityFreshness": {
    "lastPerformedMonth": "2026-09",
    "completedCountLast12Months": 4
  }
}
```

### 6.3 확신 수준 높음, Risk Signal 있음

정상 완료 10회 다음 노쇼 1건. `R = 0.839` → `84`.

```json
{
  "artistId": "0192f3a4-7b1c-7d2e-8f00-1a2b3c4d5e6f",
  "policyVersion": "reliability-v1",
  "verifications": [
    { "type": "EXTERNAL_ACCOUNT", "provider": "SOUNDCLOUD" }
  ],
  "reliability": {
    "confidenceLevel": "HIGH",
    "observationCount": 11,
    "ratePercent": 84
  },
  "evidence": {
    "observations": {
      "completedCount": 10,
      "artistCancellations": {
        "noticeAtLeast7DaysCount": 0,
        "notice24HoursTo7DaysCount": 0,
        "noticeUnder24HoursCount": 0
      },
      "noShowCount": 1
    },
    "exclusions": []
  },
  "riskSignals": [
    {
      "type": "RECENT_NO_SHOW",
      "count": 1,
      "windowObservationCount": 11,
      "lastOccurredMonth": "2026-08"
    }
  ],
  "activityFreshness": {
    "lastPerformedMonth": "2026-07",
    "completedCountLast12Months": 10
  }
}
```

### 6.4 에러

```json
{
  "code": "ARTIST_NOT_FOUND",
  "message": "아티스트를 찾을 수 없습니다."
}
```

## 7. 내부 일괄 조회 계약

추천 응답 조합(Spring 내부)에서 쓰는 Application Service 계약이다. HTTP로 공개하지 않는다. 추천은 곡 단위이므로 추천 곡들의 아티스트 ID를 중복 없이 모아 한 번에 조회한다.

```java
Map<UUID, TrustProfile> findByArtistIds(Collection<UUID> artistIds);
```

- 반환하는 `TrustProfile`은 §4의 HTTP 응답과 같은 스키마다.
- 공연 결과 원장과 Verification을 아티스트 수와 무관한 고정 횟수의 쿼리로 조회하고, Reliability·Risk Signal은 메모리에서 계산한다(06 §18). 아티스트마다 쿼리를 반복하지 않는다.
- 존재하지 않거나 `role = ARTIST`가 아닌 ID는 결과 Map에 넣지 않는다. 계정 상태(`SUSPENDED` 등)에 따른 제외는 호출자(추천의 Eligibility)가 이미 적용했으므로 이 계약에서 다시 거르지 않는다.
- 빈 입력은 빈 Map이다.

Verification은 여러 도메인에서 온다. `IDENTITY`는 본인확인(NSU-105), `COPYRIGHT`는 곡 권리 정보(NSU-89), `BUSINESS_REGISTRATION`·`PERFORMANCE_PARTICIPATION`·`OFFICIAL_ACTIVITY`는 증빙 확인 기록(NSU-33)이 만든다. 그래서 Verification을 읽는 포트(`VerificationReader`)는 출처 도메인마다 source를 하나씩 두고 결과를 합친다.

```java
// 출처 도메인마다 하나씩 구현한다(NSU-105: IDENTITY, NSU-89: COPYRIGHT, NSU-33: 증빙 확인 기록 세 항목)
interface VerificationSource {
    Map<UUID, List<VerificationItem>> findVerifiedByArtistIds(Collection<UUID> artistIds);
}
```

- 합치는 `VerificationReader`는 source마다 한 번씩 부른다. 쿼리 수는 source 수로 정해지고 아티스트 수와 관계없다.
- 합친 뒤 §4.3 순서로 정렬하고, 같은 (`type`, `provider`)는 하나만 남긴다.
- `IDENTITY`가 없는 아티스트의 `COPYRIGHT`는 버린다(§4.2 불변식 8). 정상 흐름에서는 생기지 않는 데이터 불일치라, 버릴 때 아티스트 ID를 담아 경고 로그를 남긴다.
- source 하나가 실패하면 Trust Profile 조회 전체가 실패한다. 빠진 항목을 "확인 안 됨"으로 보여 주지 않기 위해서다.

## 8. 테스트 기준

| 기준 | 근거 |
|---|---|
| §3의 상태 코드와 `code`가 표대로 나온다 | 본 문서 |
| 축약형 UUID(`1-2-3-4-5`)는 `400 INVALID_ARTIST_ID`이고, 응답의 `artistId`는 소문자다 | §1 |
| 같은 (`type`, `provider`)의 Verification은 한 번만 나온다 | §4.3 |
| YouTube 연결을 본인 해제나 ID 확인 작업이 지우면 다음 조회에서 `EXTERNAL_ACCOUNT`·`YOUTUBE`가 빠진다. Spotify만 연결한 아티스트에게는 나오지 않는다 | §4.3, [06 §11.1](./06_external_accounts.md) |
| 실명 본인확인을 마친 아티스트는 `verifications`에 `IDENTITY`가 있고, §5의 본인확인 정보와 출처는 응답에 없다 | §4.3·§5 |
| 등록정보 일치 곡이 있어도 `IDENTITY`가 없으면 `COPYRIGHT`가 나오지 않는다 | §4.2 불변식 8, §7 |
| 증빙 확인 기록이 있는 항목만 그 아티스트의 `verifications`에 나오고, runbook으로 취소하면 다음 조회에서 빠진다. 다시 기록하면 다시 나온다 | §4.3, artist_trust_architecture/10 |
| 증빙 확인 기록의 확인 시각·운영자·취소 사유가 응답에 없다 | §5 |
| 일괄 조회의 쿼리 수가 아티스트 1명과 100명에서 같다 | §7 |
| `401`·`403`도 `{code, message}` 형식이다 | 00_conventions §8, ADR-007 |
| §4.2 불변식이 모든 응답에서 성립한다 | 본 문서 |
| 관측 0~3건이면 `ratePercent = null` | `TRUST-149`, NSU-70 AC |
| 계산 제외 결과가 조합별 건수로 나온다 | `TRUST-149`, NSU-70 AC |
| Verification 유무가 `reliability`를 바꾸지 않는다 | `TRUST-152`, NSU-70 AC |
| §6.2·§6.3의 이력에서 같은 응답이 나온다 | 04 §9 |
| 일괄 조회의 쿼리 수가 아티스트 수에 비례하지 않는다 | 06 §18, NSU-70 AC |
| MVP(원장 없음)에서 §6.1 형태가 나온다 | `TRUST-149`, NSU-70 AC |
| §5의 값이 응답 JSON 어디에도 나타나지 않는다 | `TRUST-150`, 04 D17 |
