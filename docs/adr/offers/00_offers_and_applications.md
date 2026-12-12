# ADR: 섭외 건 — 지원과 섭외 요청의 보내기·목록·취소·거절 (NSU-256)

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정)
- 결정일: **2026-12-12** (김동엽, NSU-256 설계 세션 design-nsu-256). Linear priority가 Medium이라 설계 후보 경쟁(architect)은 하지 않았다(engineering-router 2.2절). 범위(H1~H3)는 2026-12-12 사용자가 정했다(`nsu-256-offer-scope`). 지원 자격(H4), 탈퇴 파기(H5), PRIVATE 행사의 당사자 열람(H6), PRIVATE 행사 지원(H7), 섭외 건이 있는 행사의 삭제(H8)는 같은 날 지휘 세션이 정했다. 나머지는 근거 문서와 이 문서의 비교표로 정했다
- 요구사항: SSOT `APP-057`(Application), `BOOKING-058`(Direct Offer), `BOOKING-059`(Counter Offer. 이번에는 "기존 Offer를 수정하지 않는다"만 쓴다), `DM-060`(외부 연락처 공유 허용), `DOMAIN-109`(Offer 상태), `EVT-041`(EVENT_PARTNER의 Direct Offer·지원자 관리), `EVT-044`(v1.27 초안. "Offer·섭외 당사자의 열람은 Offer 설계에서 정한다"), `RIGHTS-024`(`VERIFIED_ARTIST`), `ART-028`(출연료는 EVENT_PARTNER에게만 공개), `AUTH-162`(탈퇴 때 DB 개인정보 즉시 파기), `SEC-120`(개인정보 최소화)
- 관련
  - 이슈: [NSU-256](https://linear.app/nsu-capstone/issue/NSU-256). 뒤에 붙는 일: NSU-167(회원 탈퇴, 강석윤 님), NSU-165·NSU-133(개인정보처리방침), 수락·Counter Offer(이슈 없음, "넘기는 것")
  - 계약: [22 섭외 API](../../api/22_offers.md)(새 문서. 19는 회원 탈퇴 #428, 20·21은 다른 이슈가 쓴다), [03 행사 API](../../api/03_events.md) §0·§3.2·§3.4·§5.6·§9(이 PR은 §0 두 줄, §4 한 문장, §5.6 한 줄, §9 오류 표 한 행과 검사 순서 표 "삭제" 행을 고친다), [18 관심 아티스트 API](../../api/18_saved_artists.md) §2.2(아티스트 카드), [01 Trust Profile](../../api/01_trust_profile.md) §4, [10 댓글 API](../../api/10_event_comments.md) §3(본문 정규화), [00 공통 규칙](../../api/00_conventions.md) §2·§4·§5·§6·§8·§10.1·§12
  - ADR: [event_management/06](../event_management/06_private_event_access_policy.md) 결정 15(이 ADR이 고친다), [event_management/02](../event_management/02_event_soft_delete.md) 16행(이 ADR이 적용한다), [event_management/04](../event_management/04_event_content_invariants_and_access.md)(판정을 부르는 연산에 `APPLY`를 더한다), [artist_schedule/00](../artist_schedule/00_artist_schedule_api.md) Consequences(결정 20), [saved_artists/00](../saved_artists/00_saved_artists_api.md) D10·D11(대상 확인, 탈퇴 트리거), [event_comments/00](../event_comments/00_public_event_comments.md)(쓰기 자격, `lock_timeout`, `503`), [authentication/02](../authentication/02_account_withdrawal.md) D4(예외를 하나 더한다), [user_request_limit/00](../user_request_limit/00_per_account_request_limits.md)(새 한도), [logging/00](../logging/00_structured_logs_and_request_id.md)
- 확인한 버전: Spring Boot 4.1.1, Java 25, PostgreSQL 18. PostgreSQL 문서(Context7)로 네 가지를 확인했다. ① REPEATABLE READ는 트랜잭션에서 처음 실행한 일반 문장(`SET` 같은 유틸리티 문장 제외)의 스냅숏을 끝까지 쓴다. ② REPEATABLE READ에서 스냅숏 뒤에 커밋된 변경이 있는 행을 고치거나 잠그면 직렬화 실패(`40001`)다. ③ FK 검사는 참조하는 행을 `FOR KEY SHARE`로 잠근다. 이 잠금은 `FOR UPDATE`와 부딪히고 `FOR NO KEY UPDATE`와는 부딪히지 않는다. ④ 유일 인덱스에 같은 키를 동시에 넣으면 나중 쪽은 앞 트랜잭션이 끝날 때까지 기다린 뒤 `23505`다

---

## Decision

1. **지원과 섭외 요청을 표 하나(`offers`)에 담는다.** 둘을 합쳐 섭외 건(Offer)이라 한다. 보낸 쪽은 `initiator`다. `ARTIST`면 지원(Application, `APP-057`), `EVENT_PARTNER`면 섭외 요청(Direct Offer, `BOOKING-058`)이다. 한 행은 행사 하나와 아티스트 한 명 사이의 보내기 한 번이다.
2. **저장 상태는 `SENT`(보냄)·`CANCELLED`(보낸 쪽이 취소)·`REJECTED`(받은 쪽이 거절) 셋이다.**
   - `DOMAIN-109`의 `DRAFT`·`COUNTERED`·`ACCEPTED`·`EXPIRED`는 쓰지 않는다. 수락과 Counter Offer를 만들 때 더한다(H3).
   - 보낸 뒤에는 출연료·메시지·대상을 바꾸지 않는다(`BOOKING-059` "기존 Offer를 수정하지 않는다"). DB 변경 가드가 막는다.
   - 행사의 취소·시작은 섭외 건 상태로 옮기지 않는다. 아티스트 쪽 응답의 행사 요약(`status`, 일시)으로 보여 준다.
3. **엔드포인트는 여섯이다.** OpenAPI 태그는 `섭외`다.
   - `POST /api/v1/events/{eventId}/applications`: 지원. ARTIST. 본문 `{fee, message}`. `201`과 섭외 건.
   - `POST /api/v1/events/{eventId}/offers`: 섭외 요청 보내기. 그 행사의 등록자. 본문 `{artistId, fee, message}`. `201`과 섭외 건.
   - `GET /api/v1/events/{eventId}/offers?initiator&page&size`: 그 행사의 섭외 건 목록. 등록자. 항목마다 아티스트 카드와 Trust Profile.
   - `GET /api/v1/me/offers?initiator&eventId&page&size`: 내 섭외 건 목록. ARTIST. 항목마다 행사 요약.
   - `PUT /api/v1/offers/{offerId}/cancellation`: 취소. 보낸 쪽. 본문 없음, `204`.
   - `PUT /api/v1/offers/{offerId}/rejection`: 거절. 받은 쪽. 본문 없음, `204`.
4. **같은 행사·같은 아티스트 사이에 진행 중(`SENT`)인 섭외 건은 하나다.** DB의 부분 유일 인덱스가 지킨다. 이미 있으면 `409 OFFER_ALREADY_EXISTS`다.
   - 상대가 거절한 방향으로는 다시 보낼 수 없다(`409 OFFER_REJECTED`). 거절한 쪽은 반대 방향으로 보낼 수 있다. 자기가 취소한 방향은 다시 보낼 수 있다.
   - 멱등 키(`Idempotency-Key`)는 쓰지 않는다. 응답을 받지 못해 다시 보내면 `409 OFFER_ALREADY_EXISTS`이고, 화면은 목록을 다시 읽는다.
5. **지원은 `VERIFIED_ARTIST`이면서 아티스트 프로필이 있는 사람만 한다**(H4). 아니면 `403 IDENTITY_VERIFICATION_REQUIRED`·`403 PROFILE_REQUIRED`다(댓글과 같은 code).
   - 섭외 요청을 받는 아티스트는 `ACTIVE` ARTIST면 된다. 본인확인과 프로필을 요구하지 않는다. 아니면 `404 ARTIST_NOT_FOUND`다.
   - 섭외 요청은 그 행사의 등록자(`ACTIVE` EVENT_PARTNER)만 보낸다.
6. **보내기는 `OPEN`이고 시작 전인 행사에만 된다.** 아니면 `409 EVENT_CANCELLED`·`409 EVENT_ALREADY_STARTED`다.
   - PRIVATE 행사에도 열람 판정을 통과한 아티스트는 지원한다(H7). 통과하지 못하면 상세 조회와 같은 `404 EVENT_NOT_FOUND`다.
   - `EventAccess.Operation`에 `APPLY`(잠그지 않음, 볼 수 있는 사람, `OPEN`·시작 전), `OFFER`(행 잠금, 등록자, `OPEN`·시작 전), `OFFER_LIST`(잠그지 않음, 등록자, 상태 무관)를 더한다.
   - 판정은 `VIEW`와 `APPLY`에서 한다. [event_management/06](../event_management/06_private_event_access_policy.md) 결정 15를 이 PR에서 고친다.
7. **지원 트랜잭션은 `REPEATABLE READ`이고 나머지 쓰기는 `READ COMMITTED`다.**
   - 지원은 행사와 판정 데이터(본인확인, 프로필, 일정)를 한 스냅숏에서 읽는다(06 결정 3과 같은 이유).
   - 등록자의 행사 수정·취소·삭제는 `READ COMMITTED` 그대로다. 지원과 겹쳐도 등록자 쪽은 `40001`로 끝나지 않는다.
   - 모든 쓰기는 `lock_timeout = '3s'`다. `40001`·`40P01`·`55P03`과 삽입 가드 위반(`23514`, 제약 이름 `offers_insert_guard`)은 `503 OFFER_BUSY`다. 다시 보내면 그때의 상태로 판단한다. 다른 `23514`는 코드 결함이라 `500`이다.
8. **잠금은 호출자 `users` 행(`FOR SHARE`)부터 잡는다.**
   - 지원: 호출자 → 등록자 `users` 행(`FOR SHARE`) → 같은 쌍의 진행 중 섭외 건(`FOR SHARE`) → INSERT. 행사 행은 수정용으로 잠그지 않는다(`FOR UPDATE`·`FOR NO KEY UPDATE` 없음). INSERT 때 FK 검사와 삽입 가드가 `FOR KEY SHARE`를 잡을 뿐이다.
   - 섭외 요청: 호출자 → 행사 행(`FOR UPDATE`. `EventAccess`의 등록자 잠금) → 대상 아티스트 `users` 행(`FOR SHARE`) → 같은 쌍의 진행 중 섭외 건(`FOR SHARE`) → INSERT. 같은 등록자의 행사 취소·삭제와 겹쳐도 취소·삭제된 행사에 섭외 요청이 생기지 않는다.
   - 취소·거절: 호출자 → 섭외 건 행(`FOR UPDATE`).
   - 같은 쌍의 진행 중 섭외 건을 잠가 확인하므로, 그 섭외 건이 막 거절·취소되는 순간에 온 보내기도 거절·취소가 끝난 뒤의 상태로 판단한다.
9. **목록은 둘이다.**
   - 등록자는 행사별 목록에서 아티스트 카드(18 §2.2와 같은 모양)와 Trust Profile(01 §4)을 본다.
   - 아티스트는 내 섭외 건 목록에서 행사 요약을 본다. `eventId`로 한 행사만 거를 수 있다. 행사 상세 화면은 이것으로 "이미 지원함"을 안다. 행사 상세 응답은 바꾸지 않는다.
   - 둘 다 00 §5 offset 페이지(`PageResponse`)다. 정렬은 보낸 시각 내림차순, 같으면 `id` 내림차순이다. `initiator`로 지원·섭외 요청을 거른다.
   - 한 읽기 트랜잭션(`readOnly`, `REPEATABLE READ`)의 일괄 조회다. 이미지 주소는 그 트랜잭션이 끝난 뒤 만든다.
10. **섭외 건은 당사자 둘만 본다.**
    - 행사가 삭제되지 않았고 상대 계정이 `ACTIVE`인 섭외 건만 목록에 보이고 센다. 숨은 섭외 건의 취소·거절은 `404 OFFER_NOT_FOUND`다.
    - 당사자가 아니어도 `404 OFFER_NOT_FOUND`다. 당사자가 반대쪽 연산을 부르면(보낸 쪽의 거절, 받은 쪽의 취소) `403 ACCESS_DENIED`다.
11. **당사자는 PRIVATE 행사의 요약도 자기 섭외 건 목록에서 본다**(H6).
    - 요약은 행사명·일정·지역·장소·상태·공개 범위·선택정보(03 §3.4)다. 예산·설명·등록자 정보는 넣지 않는다.
    - H6 (가)는 행사명·일정·지역·상태를 적었다. 장소·공개 범위·선택정보는 `BOOKING-058` 때문에 더했다. NSU-257이 더하는 `venueAddress`(주소)는 넣지 않는다. 자유 입력이라 개인정보가 들어갈 수 있고 탈퇴 때 비우는 칸이라, 257이 머지된 뒤 따로 정한다(지휘 세션). `BOOKING-058`은 섭외 건에 담을 최소 항목으로 공연일·공연시간·리허설시간·장소·교통·숙박·장비·특수조건을 둔다. 이 항목은 행사의 일정·장소·선택정보(03 §3.4)에 있다. 당사자도 PRIVATE 행사의 상세는 `404`일 수 있어 목록에서 봐야 판단할 수 있다.
    - 행사 상세(`GET /api/v1/events/{eventId}`)의 열람 규칙은 그대로다.
    - 요약은 지금의 행사 값이다. 보낸 뒤 행사가 바뀌었는지는 `isEventUpdated`로 알린다(보낼 때의 `revision`과 비교).
12. **상태 바꾸기는 취소와 거절뿐이다**(H3). 수락(매칭 성사)과 Counter Offer는 후속이다.
    - 같은 상태로 다시 보내면 `204`, 다른 끝 상태면 `409 OFFER_ALREADY_CLOSED`이다.
    - 행사 상태와 관계없이 된다. 취소한 행사나 시작한 행사의 섭외 건도 정리할 수 있다.
13. **입력은 출연료와 메시지다.**
    - `fee`: 필수, 원 단위 정수, 0 이상 10억 이하(행사 예산·아티스트 출연료와 같은 범위).
    - `message`: 선택. 10 §3과 같은 정규화 뒤 1000자 이하다. 정규화 뒤 비면 `null`로 저장한다.
    - 연락처 칸은 두지 않는다. 메시지에 연락처를 적는 것은 막지 않는다(`DM-060`).
14. **요청 한도는 새 `OFFER`다.** 연달아 20건, 그 뒤 1분마다 1건(1시간 최대 80건), Redis 장애 때 `MEMORY_FALLBACK`이다. 지원·섭외 요청 보내기·취소·거절이 함께 쓴다. 목록은 쓰지 않는다.
15. **표는 `offers`(V37. 머지 때 번호를 다시 정한다)다.** 열과 인덱스는 "마이그레이션 스케치"에 있다.
    - 삽입 가드: 당사자 둘이 `ACTIVE`이고 역할이 맞는지, 행사가 삭제되지 않았고 등록자가 맞는지, 새 행이 `SENT`인지 본다.
    - 변경 가드: `SENT`에서 `CANCELLED`·`REJECTED`로만 바뀌고 나머지 열은 그대로다.
16. **탈퇴하면 계정 상태 트리거가 같은 트랜잭션에서 지운다**(H5, [authentication/02](../authentication/02_account_withdrawal.md) D4의 예외).
    - 탈퇴한 사람이 보낸 것과 받은 것을 모두 지운다. `READ COMMITTED`가 아니면 예외다. 지울 행은 `id` 순서로 먼저 잠근다.
    - authentication/02는 이 PR에서 고치지 않는다. NSU-167에 표 행 추가를 요청한다.
17. **섭외 건이 있는 행사는 지울 수 없다**(H8, [event_management/02](../event_management/02_event_soft_delete.md) 16행 적용).
    - 등록자 목록에 보이는 섭외 건이 상태와 관계없이 하나라도 있으면 `DELETE /api/v1/events/{eventId}`는 `409 EVENT_HAS_OFFERS`다. 행사 취소는 된다.
    - 행사 모듈이 질문 모양의 포트(`HasOffers`, 이름은 구현 때 정함)를 두고 offers 모듈이 구현한다(`CanViewPrivateEvent`와 같은 방향이라 모듈 순환이 없다). `EventService`의 삭제 메서드는 행사 행을 잠근 뒤 이 포트를 한 번 부른다.
    - 03은 §0 범위 표 한 줄, §5.6 한 줄, §9 오류 표 한 행과 검사 순서 표의 "삭제" 행만 고친다(2026-12-12 지휘 세션 허용·알림). 03 §4의 "Offer 설계에서 정한다"는 이 ADR(결정 11)을 가리키며, 03 본문의 나머지는 NSU-257 범위라 고치지 않는다.
18. **로그에는 출연료·메시지를 남기지 않는다.**
    - 이 모듈의 로그 문장은 `503 OFFER_BUSY`가 될 때의 WARN 하나다. 사용자·행사 식별자 없이 SQLSTATE만 남긴다.
    - 지원의 판정 거부는 06 결정 8의 INFO 줄이 그대로 남는다(같은 판정이다). 열람 허용 INFO는 상세 조회에서만 남는다.
19. **OpenAPI 태그 `섭외`를 00 §10.1 목록에 더하고 `OpenApiDocsIntegrationTest`의 operation 수를 6 늘린다.**
20. **보내기와 지원은 아티스트 일정을 다시 확인하지 않는다**([artist_schedule/00](../artist_schedule/00_artist_schedule_api.md) Consequences가 Offer 설계에 맡긴 것).
    - 섭외 건은 협의를 여는 요청이고 성사가 아니다. 일정이 막히는 것은 성사 때다.
    - 일정은 아티스트가 스스로 적는 값이다. 막힌 시간에도 협의할지는 받는 아티스트가 정하고, 거절할 수 있다.
    - 섭외 요청의 대상은 주로 추천 결과나 관심 아티스트에서 고른다. 추천 결과는 이미 일정 조건(Eligibility)을 통과한 아티스트다. PRIVATE 행사의 지원은 열람 판정(06)이 일정을 본다.
    - 성사 때의 `BOOKED` 처리와 일정 재확인은 수락 설계가 정한다("넘기는 것").

## Context

### 요구사항과 이미 정한 것

- `APP-057`: Artist는 Event에 직접 지원할 수 있다. 지원에는 Artist, Event, 희망 출연료, 메시지, 관련 Work, 추가조건이 "포함될 수 있다".
- `BOOKING-058`: EVENT_PARTNER는 Artist에게 직접 Offer를 보낼 수 있다. 최소 항목은 Event, Artist, Performance Fee, 공연일, 공연시간, 리허설시간, 장소, 교통, 숙박, 장비, 특수조건이다. Performance Fee는 협의 조건이고 결제·정산을 뜻하지 않는다.
- `BOOKING-059`: 양측 모두 Counter Offer를 만든다. 기존 Offer를 수정하지 않고 Revision으로 관리한다. 양측이 같은 Revision을 Accept하면 매칭 성사다.
- `DM-060`: 외부 연락처(전화번호, 카카오톡, 이메일) 공유를 허용한다.
- `DOMAIN-109`: Offer 상태는 `DRAFT`, `SENT`, `COUNTERED`, `ACCEPTED`, `REJECTED`, `EXPIRED`, `CANCELLED`다. 전이는 정하지 않았다.
- `EVT-044`(v1.27 초안)와 03 §4: "Offer·섭외 당사자의 열람은 Offer 설계(`BOOKING-058`·`059`)에서 정한다."
- [event_management/02](../event_management/02_event_soft_delete.md) 16행과 03 §5.6: "Offer가 생기면 Offer가 있는 행사는 삭제를 막고 취소만 허용한다." 행사 삭제는 소프트 삭제다. EVENT_PARTNER가 탈퇴할 때도 행사를 소프트 삭제한다(authentication/02 D8). 행사 행을 실제로 지우는 길은 없다.
- [event_management/06](../event_management/06_private_event_access_policy.md) 결정 15: PRIVATE 판정은 상세 조회(`VIEW`)에서만 한다. 쓰기 트랜잭션을 REPEATABLE READ로 바꾸면 등록자끼리의 동시 수정이 `40001`로 끝나기 때문이다.
- 03 §3.1: 예산의 단위는 원이고 아티스트 출연료·Offer 금액과 같다. 예산과 아티스트 출연료는 0 이상 10억 이하다(V5, 09 §3).
- 03 §0: 03은 Offer·지원과 `DOMAIN-108`의 나머지 행사 상태(`MATCHED` 등) 전이를 정하지 않는다. 이 ADR도 행사 상태 전이는 정하지 않는다(H3).

### 화면 (2026-12-12 `main` d4819116)

- 아티스트 마이페이지 "섭외 요청" 탭(`booking-requests-tab.jsx`)은 받은 요청 목록 자리만 있다. 행사명·일정·지역·요청 상태를 보여 주겠다고 적혀 있고 버튼은 없다.
- 행사 상세의 "이 행사에 지원하기" 버튼(`event-detail.jsx` 187행)은 알림만 띄운다. 안내 문구는 "출연료는 지원할 때 적고, 행사 관계자와 협의해서 정해요"다.
- 등록자 쪽의 "섭외 요청 보내기" 버튼과 "받은 지원 보기" 화면은 없다. 관심 아티스트 탭 설명에만 "섭외 제안을 보내기 전에 다시 비교해 보세요"가 있다.

### 지금 코드 (2026-12-12 `main` d4819116)

- `EventAccess.Operation`은 `VIEW`, `UPDATE`, `CANCEL`, `DELETE`, `RECOMMEND`, `COMMENT`, `RECOMMENDATION_RESULT`다. PRIVATE 판정은 `VIEW`에서만 돈다. 판정 포트의 예외는 ERROR 로그 뒤 `404`다(06 결정 2).
- 쓰기 자격: `AccountWriteAccess.requireActive`(`users` 행 `FOR SHARE`, 아니면 `403 ACCESS_DENIED`), `IdentityVerifications.isVerifiedArtist`, `ArtistProfiles.findByArtistIds`. 댓글·게시판은 이 셋을 `CommunityAuthors.requireWriter`로 묶어 쓴다.
- 관심 아티스트(V31)는 삽입 가드, 쌍 고정, 탈퇴 트리거, `lock_timeout 3s` → `503`을 쓴다. 이 ADR의 표와 트리거는 같은 모양이다.
- 행사는 소프트 삭제(`deleted_at`)와 버전(`revision`, V27)을 쓴다. 등록자의 쓰기는 행 잠금(`PESSIMISTIC_WRITE`)과 `READ COMMITTED`다.

### 사용자·지휘 결정 (2026-12-12)

질문할 때의 비교표를 그대로 옮긴다. "권장"은 질문 시점의 표현이다.

#### H1. 섭외 요청을 "보내는" API를 이번에 만든다 (보내기 버튼은 프론트에 요청)

- 결정: **(가)**. 2026-12-12 사용자(`nsu-256-offer-scope`).

- (가) 권장: 보내기 API + 아티스트 우편함 목록. 프론트에 "섭외 요청 보내기" 버튼(관심 아티스트 카드)을 요청한다.
- (나) 우편함 목록 API만 만든다. 보내는 길이 없어 늘 빈 목록이다.
- (다) 섭외 요청은 통째로 후속으로 미루고, 이번엔 지원만 한다.

| 관점 | (가) 보내기 + 우편함 | (나) 우편함만 | (다) 후속 |
|---|---|---|---|
| 정확성 | 우편함이 실제 데이터를 보여 준다 | 늘 빈 목록이라 기능이 있는 척만 한다 | 화면은 지금처럼 빈 상태 |
| 보안 | 보내는 사람 자격(행사 등록자, ACTIVE)과 받는 사람(ACTIVE 아티스트) 검사가 생긴다 | 검사할 쓰기가 없다 | 차이 없음 |
| 성능 | 쓰기 1건 = 짧은 트랜잭션 하나, 목록은 인덱스를 쓰는 페이지 | 목록만 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 수락·Counter Offer를 붙일 자리가 생긴다 | 나중에 보내기를 따로 설계 | 나중에 전부 설계 |
| 운영 부담 | 표 하나, 탈퇴 처리 하나 | 표만 있고 쓰는 곳이 없다 | 없음 |
| 사용자 경험 | 프론트가 버튼을 붙이면 양쪽이 쓴다 | 변화 없음 | 변화 없음 |
| 구현량 | 엔드포인트 2~3개 | 1개 | 0개 |

- 권장안이 이기는 관점: 정확성, 확장성, 사용자 경험.
- 전문가라면: 받는 쪽만 있는 기능은 만들지 않는다. 보내는 쪽 API와 화면 요청을 함께 낸다.

#### H2. 등록자가 받은 지원을 보는 API를 이번에 만든다 (화면은 프론트에 요청)

- 결정: **(가)**. 2026-12-12 사용자(`nsu-256-offer-scope`).

- (가) 권장: 지원 보내기 + 행사별 지원 목록(그 행사 등록자만). 프론트에 "내 행사" 탭의 지원 목록을 요청한다(`EVT-041` "지원자 관리").
- (나) 지원 보내기만 만든다. 받은 지원을 아무도 볼 수 없다.

| 관점 | (가) 보내기 + 등록자 목록 | (나) 보내기만 |
|---|---|---|
| 정확성 | 지원이 목적(등록자에게 전달)을 이룬다 | 저장만 되고 전달되지 않는다 |
| 보안 | 목록은 등록자만 본다. 다른 사람에게는 행사와 같은 `404` | 차이 없음 |
| 성능 | 목록은 행사별 인덱스를 쓰는 페이지 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 수락·거절을 붙일 자리 | 나중에 설계 |
| 운영 부담 | 차이 없음 | 아무도 읽지 않는 개인정보(메시지·희망 출연료)를 보관한다(개인정보 최소화 `SEC-120`와 어긋남) |
| 사용자 경험 | 지원자가 "보냈다"를 믿을 수 있다 | 지원해도 아무 일도 없다 |
| 구현량 | 엔드포인트 1개 더 | 없음 |

- 권장안이 이기는 관점: 정확성, 운영 부담(개인정보 최소화), 사용자 경험.
- 전문가라면: 수집한 개인정보는 쓰는 곳이 있어야 한다. 읽는 API 없이 쓰기만 열지 않는다.

#### H3. 응답 범위: 이번엔 "보낸 쪽 취소"와 "받은 쪽 거절"만 넣고 "수락(매칭 성사)"은 후속으로 둔다

- 결정: **(가)**. 2026-12-12 사용자(`nsu-256-offer-scope`).

- (가) 권장: 취소·거절만. 수락은 후속.
- (나) 수락·거절·취소 모두.
- (다) 상태 바꾸기 없음(보내기와 목록만).

수락은 SSOT에서 "양측이 같은 Offer Revision을 Accept하면 매칭 성사"(`BOOKING-059`)이고, 행사 상태 `MATCHED`(`DOMAIN-108`), 공연 가능 일정의 "확정" 표시, 신뢰 기록과 묶인다. 행사 상태와 행사 엔티티는 지금 design-nsu-257이 고치는 파일이다.

| 관점 | (가) 취소·거절 | (나) 수락까지 | (다) 없음 |
|---|---|---|---|
| 정확성 | 매칭 성사를 반쯤 만들지 않는다 | Counter Offer(Revision) 없이 수락하면 `BOOKING-059`의 "같은 Revision" 정의를 새로 해석해야 한다 | 잘못 보낸 요청을 되돌릴 수 없다 |
| 보안 | 자기 요청만 취소, 받은 요청만 거절 | 같은 검사 + 행사 상태 변경 권한 | 차이 없음 |
| 성능 | 짧은 UPDATE 하나 | 행사 행 잠금이 더해진다 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 수락은 상태 값 하나와 전이 하나로 더한다 | 지금 정하면 Counter Offer 설계를 앞당겨 묶는다 | 나중에 전이 전부 설계 |
| 운영 부담 | 차이 없음 | 행사 모듈(257)과 같은 파일을 고친다 | 차이 없음 |
| 사용자 경험 | 보낸 사람이 실수를 거두고, 받은 사람이 거절을 알린다. 진행은 메시지의 연락으로 플랫폼 밖에서 | 플랫폼 안에서 성사까지 | 상태가 늘 "보냄" |
| 구현량 | 엔드포인트 2개 | 4개 이상 + 행사 상태 | 0개 |

- 권장안이 이기는 관점: 정확성, 운영 부담(257과 겹침 없음), 구현량.
- 전문가라면: 성사는 협상(Revision)과 함께 설계한다. 지금은 양쪽이 자기 몫만 정리할 수 있게 한다.

#### H4. 지원 자격: 실명 본인확인을 마친 아티스트(`VERIFIED_ARTIST`)만 지원한다

- 결정: **(가)**. 2026-12-12 지휘 세션.

- (가) 권장: `VERIFIED_ARTIST`만. 아니면 `403 IDENTITY_VERIFICATION_REQUIRED`(댓글과 같은 code)로 화면이 본인확인으로 안내한다.
- (나) `ACTIVE` 아티스트 누구나.

`APP-057`은 자격을 정하지 않았다. `RIGHTS-024`는 `VERIFIED_ARTIST`를 PRIVATE 행사 열람과 댓글에 쓴다. SSOT 2.x는 "허위 Offer"를 막을 행위로 든다.

| 관점 | (가) VERIFIED_ARTIST | (나) ACTIVE 누구나 |
|---|---|---|
| 정확성 | 댓글(`CMT-045`)·PRIVATE 열람과 같은 기준 | 기준이 하나 더 생긴다 |
| 보안 | 실명이 확인된 사람만 등록자에게 금액·메시지를 보낸다 | 가짜 계정이 지원을 대량으로 보낼 수 있다 |
| 성능 | 쓰기마다 조회 1번(기존 `isVerifiedArtist`) | 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 나중에 풀면 깨지지 않는 변경 | 나중에 조이면 기존 사용자를 막는 변경 |
| 운영 부담 | 차이 없음 | 스팸 지원 대응이 생긴다 |
| 사용자 경험 | 본인확인 전 아티스트는 한 단계 더 거친다(곡 업로드에도 필요해 대부분 이미 했다) | 바로 지원 |
| 구현량 | 기존 검사 재사용 | 없음 |

- 권장안이 이기는 관점: 보안, 정확성, 확장성.
- 전문가라면: 상대에게 금액과 메시지를 보내는 행위는 실명 확인 뒤에 연다. 나중에 푸는 것은 쉽다.
- 섭외 요청을 받는 아티스트는 본인확인을 요구하지 않는다(`ACTIVE` 아티스트, 관심 아티스트와 같은 `404` 규칙). 보내는 쪽은 그 행사의 등록자(`ACTIVE` EVENT_PARTNER)다.

#### H5. 탈퇴 파기: 새 표도 계정 상태 트리거로 지운다 (authentication/02 D4 예외)

- 결정: **(가)**. 2026-12-12 지휘 세션.

- (가) 권장: V29(프로필 이미지)·V31(관심 아티스트)과 같은 트리거. 탈퇴한 쪽이 보낸 것과 받은 것을 모두 지운다. 2026-12-11 관심 아티스트·공연 영상 링크에서 사용자가 같은 예외를 인정했다.
- (나) NSU-167 탈퇴 절차가 직접 `DELETE`한다.

| 관점 | (가) 트리거 | (나) 탈퇴 절차 |
|---|---|---|
| 정확성 | 탈퇴 경로(API·운영자 SQL)를 가리지 않고 같은 트랜잭션에서 지운다 | 절차가 표를 빠뜨리면 남는다 |
| 보안 | 탈퇴한 사람의 메시지·희망 출연료가 남지 않는다(`AUTH-162`) | 빠뜨리지 않으면 같다 |
| 성능 | 탈퇴 UPDATE에 인덱스 문장 1~2개 | 같다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 표마다 트리거가 는다 | 절차 한 곳 |
| 운영 부담 | 강석윤 님 ADR D4 표에 한 행 더하기를 NSU-167에 요청 | NSU-167이 코드·테스트를 더한다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 이 PR에 트리거와 테스트 | NSU-167에 |

- 권장안이 이기는 관점: 정확성, 보안(선례 두 번과 같은 판단).
- 전문가라면: 이미 두 번 같은 예외를 인정했으니 같은 방식으로 일관성을 지킨다.

#### H6. PRIVATE 행사의 섭외 요청을 받은 아티스트에게 우편함 요약만 보여 주고, 행사 상세 열람 확장은 후속으로 둔다

- 결정: **(가)**. 2026-12-12 지휘 세션. H7로 지원한 아티스트도 같은 요약을 본다(Decision 11).

SSOT `EVT-044`가 "Offer·섭외 당사자의 열람은 Offer 설계에서 정한다"고 넘겼다.

- (가) 권장: 우편함 항목에 행사명·일정·지역·행사 상태를 담는다(등록자가 그 아티스트에게 보내기로 한 정보). 행사 상세(`GET /events/{id}`)의 PRIVATE 열람 규칙은 바꾸지 않는다.
- (나) 섭외 요청을 받은 아티스트도 PRIVATE 행사 상세를 열게 한다.

| 관점 | (가) 요약만 | (나) 상세 열람 |
|---|---|---|
| 정확성 | 화면이 보여 주겠다는 항목(행사명·일정·지역·상태)과 같다 | 상세를 눌러 보는 흐름까지 된다 |
| 보안 | 등록자가 고른 상대에게 요약만 간다. 열람 판정은 그대로 | 열람 판정에 "섭외 요청 받음" 조건이 더해진다 |
| 성능 | 목록 조회에 행사 조인 | 상세마다 섭외 요청 조회 1번 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 필요하면 열람 조건을 나중에 더한다 | 지금 열람 규칙을 넓힌다 |
| 운영 부담 | 행사 모듈을 고치지 않는다 | 행사 모듈(`EventAccess`·열람 판정)을 고쳐 257과 겹친다 |
| 사용자 경험 | PRIVATE 행사는 우편함에서 상세로 못 넘어간다(PUBLIC은 된다) | 넘어간다 |
| 구현량 | 없음 | 판정 수정·테스트 |

- 권장안이 이기는 관점: 보안, 운영 부담(257과 겹침 없음).
- 전문가라면: 열람 규칙은 행사 모듈이 한곳에서 바꾼다. 이번에는 요약만 주고 열람 확장은 행사 모듈 작업과 함께 한다.

#### H7. PRIVATE 행사에도 열람 판정을 통과한 아티스트의 지원을 받는다

- 결정: **(가)**. 2026-12-12 지휘 세션. 조건 ①: "판정을 통과하지 못한 아티스트의 지원은 상세 조회와 같은 404"와 "등록자 수정과 지원이 동시에 와도 등록자 쪽이 40001로 끝나지 않는다"를 테스트로 강제한다(아래 "원칙을 지키는 테스트"). 결정 15를 고칠 때 원래 이유와 이번에 해당하지 않는 근거를 함께 적는다(06 결정 15). 조건 ②: 설계 리뷰에서 REPEATABLE READ·`503` 경로에 같은 종류의 지적이 두 번 나오면 더 고치지 않고 "(나)로 먼저 내고 PRIVATE 지원은 후속"을 지휘 세션에 올린다.

배경
- SSOT APP-057은 지원 자격을 제한하지 않는다. 용어집 "아티스트용 행사 목록"은 "지원할 수 있는 행사 목록 … PRIVATE 행사는 열람 판정을 통과한 것만 나온다"로 정의한다.
- 결정 15는 쓰기 경로에서 판정하면 REPEATABLE READ가 필요해 등록자끼리 동시 수정이 40001로 끝나는 것을 피하려고 판정을 VIEW에만 두었다. 댓글은 PR #311 강석윤 님 리뷰로 판정에서 뺐다(PUBLIC만).

(가) 권장: PRIVATE도 지원 가능. EventAccess에 APPLY(잠금 없음, VIEWER, OPEN·시작 전)를 더하고 판정을 VIEW·APPLY에서 한다. 지원 트랜잭션(offers 모듈)만 REPEATABLE READ로 행사와 판정을 한 스냅숏에서 읽는다. 행사 행을 잠그지 않으므로 등록자 수정과 부딪히지 않는다.
(나) PUBLIC 행사만 지원(댓글 CMT-045와 같은 규칙). PRIVATE는 등록자의 섭외 요청으로만. 결정 15는 그대로. 화면은 PRIVATE 상세에서 지원 버튼을 숨긴다.

| 관점 | (가) PRIVATE도 판정 뒤 지원 | (나) PUBLIC만 |
|---|---|---|
| 정확성 | APP-057·용어집 "지원할 수 있는 행사 목록"과 맞다 | SSOT에 없는 제한, 목록에는 보이는데 지원은 안 된다 |
| 보안 | 상세 조회와 같은 판정 코드, 실패는 같은 404(존재를 숨김) | 판정 없음, 404 |
| 성능 | 지원마다 판정 조회 3~4개 + RR. 스냅숏 뒤 users 행이 바뀌면 드물게 503 OFFER_BUSY | 판정 조회 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 판정이 도는 쓰기 길이 하나 생긴다(지원만) | 그대로 |
| 운영 부담 | 결정 15 문장과 EventAccessTest 수정(행사 모듈 파일) | EventAccess 상수만 |
| 사용자 경험 | PRIVATE 행사를 본 아티스트가 바로 지원 | 보이는 행사에 지원 못 함 |
| 구현량 | 판정 연결·RR·503·테스트 | 적다 |

권장 이유: 사용자 경험, 정확성. grill-done 전까지 답이 없으면 (가)로 쓰고 Codex 설계 리뷰를 받는다. (나)면 그 부분만 고친다.

#### H8. 섭외 건이 있는 행사의 삭제를 이번 PR에서 막는다

- 결정: **(가)**. 2026-12-12 지휘 세션(근거: event_management/02 16행이 이미 정한 것이라 사용자에게 묻지 않음). 파일 범위: 03은 §5.6 한 줄 교체와 §9 오류 표 한 행 추가만, `EventService`는 삭제 메서드와 새 포트 인터페이스만 고친다(등록·수정 경로, 엔티티, DTO, `EventController`는 design-nsu-257 몫). 그 뒤 지휘 세션이 §9 검사 순서 표 "삭제" 행 한 줄도 확인했다(#389와 겹치지 않음). 03 §0 둘째 줄과 §4 323행은 문서 정합성 검사 뒤 지휘 세션에 알리고 고쳤다(06 결정 15와 맞추기).

배경
- ADR event_management/02 16행과 계약 03 §5.6이 "Offer가 생기면 Offer가 있는 행사는 삭제를 막고 취소만 허용한다"고 정했다. 이번 PR이 Offer(지원·섭외 요청)를 처음 만든다.
- 적용하려면 행사 모듈(EventService 삭제 경로)과 03 본문(§5.6 한 줄 교체, §9 오류 표 한 행)을 고쳐야 한다. 지휘 지시 "03_events.md 본문은 건드리지 않는다"와 부딪혀 먼저 묻는다.

(가) 권장: 이번 PR에서 적용한다.
- 등록자 목록에 보이는 지원·섭외 요청(상태 무관: 보냄·취소·거절)이 하나라도 있는 행사의 DELETE는 409 EVENT_HAS_OFFERS(새 code)다. 취소(PUT /cancellation)는 그대로 된다.
- 행사 모듈이 포트 인터페이스 하나를 두고 offers가 구현한다(CanViewPrivateEvent와 같은 방향이라 모듈 순환이 없다). EventService 삭제는 행사 행을 잠근 뒤 이 포트를 한 번 부른다.
- 삭제와 보내기가 겹쳐도 삭제된 행사에 요청이 생기지 않게, offers 삽입 가드가 행사 행을 FOR KEY SHARE로 읽어 deleted_at을 확인한다. FK 검사가 INSERT 때 이미 잡는 잠금과 같은 세기다.
- 03 §5.6 한 줄 교체, §9 오류 표 한 행 추가.

(나) 후속으로 미룬다.
- 이번 PR은 행사 삭제를 그대로 둔다. 삭제된 행사의 지원·섭외 요청은 양쪽 목록에서 숨고, 취소·거절은 404다.
- 수락·Counter Offer 설계(또는 묶음 이슈 항목)에서 삭제 막기를 더한다. ADR offers/00에 "ADR 02 규칙 적용 보류"를 적는다.

| 관점 | (가) 지금 적용 | (나) 후속 |
|---|---|---|
| 정확성 | ADR 02·03 §5.6의 확정 결정대로 | 확정 결정의 적용 시점이 늦어진다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 삭제에 EXISTS 조회 1번(인덱스). 삽입 가드의 행사 행 조회 1번(FK와 같은 잠금) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 수락(매칭 성사) 뒤에도 같은 규칙을 그대로 쓴다 | 수락을 만들 때 함께 넣어야 한다 |
| 운영 부담 | 행사 모듈 파일 2개(EventService, 새 포트)와 03 두 줄. 257과 겹치는지 확인 필요 | 읽는 사람 없는 숨은 행(메시지·희망 출연료)이 탈퇴 전까지 남는다 |
| 사용자 경험 | 아티스트의 지원·받은 요청이 사라지지 않고 "행사 취소"로 남는다. 등록자는 그런 행사를 지우지 못하고 취소한다 | 등록자가 행사를 지우면 아티스트 쪽 항목이 말없이 사라진다 |
| 구현량 | 테스트 3~4개(삭제 409, 상태 무관, 숨은 요청은 세지 않음, 삭제·보내기 동시), 1시간 안팎 | 없음 |

권장 이유: 정확성(확정 결정), 사용자 경험(말없이 사라지는 항목 방지). 257이 EventService 삭제나 03 §5.6·§9를 고치면 (나)로 하고 후속 항목을 만든다.
grill-done 전까지 답이 없으면 (가)로 쓰고 설계 리뷰를 받는다. (나)면 그 부분만 고친다.

## Rationale

### D1 표 하나

| 관점 | (가) 표 하나 + `initiator` (권장) | (나) 지원 표와 섭외 요청 표 |
|---|---|---|
| 정확성 | "같은 쌍에 진행 중 하나"(D4)를 부분 유일 인덱스 하나로 지킨다. 지원과 섭외 요청이 같은 쌍에 함께 열리지 않는다 | 두 표에 걸친 규칙은 인덱스로 지킬 수 없어 잠금이 더 든다 |
| 보안 | 당사자 판정, 숨김, 탈퇴 파기가 한 곳에 있다 | 같은 규칙을 두 번 쓰고 둘이 어긋날 수 있다 |
| 성능 | 목록이 표 하나를 읽는다 | 둘을 함께 보는 목록은 두 표를 합쳐 정렬한다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 수락·Counter Offer(Revision)가 누가 시작했든 같은 대화에 붙는다(`BOOKING-059` "양측 모두") | 대화 하나가 두 표에 흩어진다 |
| 운영 부담 | 트리거·인덱스 한 벌 | 두 벌 |
| 사용자 경험 | 차이 없음(화면은 `initiator`로 나눠 보여 준다) | 차이 없음 |
| 구현량 | 적다 | 많다 |

- 권장안이 이기는 관점: 정확성, 확장성, 운영 부담. 지원과 섭외 요청은 보낸 쪽만 다르고 담는 값(출연료, 메시지)과 상태가 같다.

### D2 저장 상태 셋

- `DRAFT`는 두지 않는다. 화면에 임시 저장이 없고, 보내기 전의 값은 화면이 들고 있다.
- `COUNTERED`·`ACCEPTED`는 수락·Counter Offer를 만들 때 더한다(H3). enum 값을 더하는 것은 00 §3의 깨지지 않는 변경이다.
- `EXPIRED`는 두지 않는다. 만료시키는 작업(스케줄러)이 필요하고, 행사가 시작했는지는 응답의 행사 요약으로 보인다.
- 행사의 취소·시작을 섭외 건 상태로 옮기지 않는 이유: 행사 취소에 섭외 건 쓰기를 붙이면 행사 모듈(257)의 취소 경로를 고쳐야 한다. 행사 상태는 이미 응답에 있다.

### D3 보내기 엔드포인트 둘

| 관점 | (가) `/applications`(ARTIST)와 `/offers`(등록자) (권장) | (나) `POST /events/{eventId}/offers` 하나, 역할로 갈림 |
|---|---|---|
| 정확성 | 본문 모양이 엔드포인트마다 하나다(`artistId` 있음·없음) | `artistId`가 역할에 따라 필수·금지라 스키마로 나타내기 어렵다 |
| 보안 | URL 규칙(`SecurityConfig`)이 역할을 먼저 막는다 | 서비스 안에서 역할로 가른다 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 지원에만 붙는 조건(본인확인, 판정)과 섭외 요청에만 붙는 조건(대상 아티스트)이 따로 자란다 | 한 메서드에 분기가 쌓인다 |
| 운영 부담 | OpenAPI operation 하나가 한 가지 일을 한다 | 문서에 역할별 설명을 덧붙인다 |
| 사용자 경험 | 차이 없음 | 차이 없음 |
| 구현량 | 컨트롤러 메서드 하나 더 | 적다 |

- 권장안이 이기는 관점: 정확성, 보안.
- 목록과 상태 바꾸기는 섭외 건 자원(`/offers`) 하나로 둔다. 등록자의 행사별 목록(`GET /events/{eventId}/offers`)은 지원과 섭외 요청을 함께 보여 주고 `initiator`로 거른다.
- 상태 바꾸기는 00 §2의 상태 전이 규칙(`PUT` + 단수 명사 하위 자원, 03의 `/cancellation`과 같음)을 따른다.

### D4 같은 쌍의 중복

| 관점 | (가) `SENT` 부분 유일 인덱스 (권장) | (나) 멱등 키(00 §8) | (다) 앱에서만 확인 |
|---|---|---|---|
| 정확성 | 동시 요청에서도 진행 중 하나다(`23505` → `409`) | 같은 키의 재전송만 막는다. 다른 키로 두 번 보내면 둘 생긴다 | 동시 요청에서 둘 생긴다 |
| 보안 | 차이 없음 | 키 저장소가 하나 더 생긴다 | 차이 없음 |
| 성능 | 인덱스 하나 | 키 표 쓰기가 더해진다 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | Revision이 생겨도 "진행 중 대화 하나"로 남는다 | 대화 규칙과 따로 논다 | 차이 없음 |
| 운영 부담 | 없음 | 키 보관 기간을 관리한다 | 없음 |
| 사용자 경험 | 응답이 끊겨 다시 보내면 `409`이고 화면은 목록을 다시 읽는다 | 다시 보내도 `201` | 같은 요청이 둘 보인다 |
| 구현량 | 적다 | 많다 | 적다 |

- 권장안이 이기는 관점: 정확성. "진행 중 하나"는 재전송과 관계없는 업무 규칙이라 키가 아니라 인덱스로 지킨다. 재전송에 `409`가 오는 대가는 화면이 목록을 다시 읽는 것으로 충분하다.

### D4-1 거절 뒤 다시 보내기

| 관점 | (가) 거절당한 방향만 막음 (권장) | (나) 막지 않음 | (다) 그 쌍을 영구히 막음 |
|---|---|---|---|
| 정확성 | 거절의 뜻("이 요청은 받지 않는다")이 남는다 | 거절 직후 같은 요청이 다시 온다 | 거절한 쪽이 마음을 바꿔도 보낼 수 없다 |
| 보안 | 거절당한 쪽이 반복 요청으로 상대를 괴롭히지 못한다 | 거절해도 반복 요청이 온다(요청 한도만 막음) | 가장 강하다 |
| 성능 | 보내기마다 쌍 조회 1번(인덱스) | 없음 | 같음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 거절 해제나 기간 만료를 나중에 더할 수 있다 | 차이 없음 | 풀려면 규칙을 바꾼다 |
| 운영 부담 | 차이 없음 | 괴롭힘 신고 대응이 생긴다 | 차이 없음 |
| 사용자 경험 | 거절한 쪽은 반대 방향으로 먼저 연락할 수 있다. 자기가 취소한 것은 다시 보낼 수 있다 | 거절이 의미 없다 | 실수로 거절하면 되돌릴 수 없다 |
| 구현량 | 쌍 조회 하나 | 없음 | 같음 |

- 권장안이 이기는 관점: 보안(반복 요청 방지), 사용자 경험(거절한 쪽의 선택은 남김).
- 검사 순서는 `OFFER_ALREADY_EXISTS` 다음 `OFFER_REJECTED`다. 진행 중인 섭외 건이 있으면 그것이 화면이 보여 줄 상태이기 때문이다.
- 진행 중인 섭외 건을 찾을 때 그 행을 `FOR SHARE`로 잠근다. 같은 순간에 상대가 그 섭외 건을 거절하면 보내기는 거절이 끝날 때까지 기다린 뒤 거절된 상태를 보고 `409 OFFER_REJECTED`다(지원은 REPEATABLE READ라 `503 OFFER_BUSY`이고, 다시 보내면 `409 OFFER_REJECTED`). 잠그지 않으면 거절이 커밋되기 직전의 `SENT`를 읽어 `409 OFFER_ALREADY_EXISTS`를 돌려준다. 부분 유일 인덱스가 있어 새 행이 생기지는 않지만, 화면은 실제와 다른 이유를 보여 준다. 상대가 막 취소한 경우도 같다. 잠그면 취소가 끝난 뒤 새 섭외 건이 `201`로 들어간다.

### D5 지원 자격 (H4)

- `VERIFIED_ARTIST`와 프로필을 요구한다. 프로필이 없으면 등록자 목록의 아티스트 카드가 비어 판단할 수 없고, PRIVATE 행사의 판정도 프로필이 없으면 거부한다(06 결정 1).
- 검사는 댓글의 `CommunityAuthors.requireWriter`와 같은 순서(계정 → 본인확인 → 프로필)지만 그 클래스를 쓰지 않는다. 섭외 건이 커뮤니티 모듈에 기대지 않게 하려고, 같은 세 부품(`AccountWriteAccess`, `IdentityVerifications`, `ArtistProfiles`)을 직접 쓴다.
- 섭외 요청의 대상 확인은 관심 아티스트 D10과 같다. 대상이 `ACTIVE` ARTIST인지 `FOR SHARE`로 보고 아니면 `404 ARTIST_NOT_FOUND`다. `403`을 던지는 `ArtistWriteAccess`는 쓰지 않는다.

### D6 행사 조건과 판정 (H7)

- 보내기는 `OPEN`이고 시작 전인 행사에만 된다. 열리지 않을 행사, 이미 시작한 행사에 새 협의를 여는 것은 뜻이 없다. 상태 검사는 `EventAccess`의 `State.OPEN_AND_NOT_STARTED`(수정·추천 생성과 같은 규칙과 code)를 쓴다.
- `APPLY`는 `Who.VIEWER`다. 등록자가 아닌 사람은 PUBLIC 행사면 바로, PRIVATE 행사면 판정을 통과할 때 지원한다. ARTIST만 지원하므로(URL 규칙) 등록자 자신이 지원하는 경우는 없다.
- `OFFER`·`OFFER_LIST`는 `Who.OWNER`다. 등록자가 아닌 사람은 PUBLIC 행사에 `403 ACCESS_DENIED`, PRIVATE 행사에 판정 없이 `404`다(06 결정 15와 같은 규칙).
- 판정이 `APPLY`에서도 돌기 때문에 06 결정 15를 고친다. 원래 이유가 지원에 해당하지 않는 근거는 D7이다.

### D7 지원 트랜잭션의 격리

| 관점 | (가) 지원만 `REPEATABLE READ` (권장, H7) | (나) `READ COMMITTED` + 행사 행 `FOR SHARE` | (다) 판정 없음, PUBLIC만 지원(H7의 나) |
|---|---|---|---|
| 정확성 | 행사와 판정 데이터를 한 스냅숏으로 본다(06 결정 3) | 행사는 고정되지만 판정 데이터는 문장마다 다른 시점이다 | 판정이 없어 시점 문제가 없다 |
| 보안 | 상세 조회와 같은 판정, 실패는 같은 `404` | 같음 | PRIVATE 지원이 없다 |
| 성능 | 스냅숏 뒤 행사·계정이 바뀌면 지원이 드물게 `503`. 등록자의 `FOR UPDATE`는 지원의 INSERT부터 커밋까지만 기다릴 수 있다(FK 검사와 같은 잠금) | 등록자의 `FOR UPDATE`가 지원 트랜잭션 전체를 기다린다 | 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 판정이 도는 쓰기는 지원 하나다 | 같음 | 차이 없음 |
| 운영 부담 | 06 결정 15를 고친다 | 같음 + 잠금 순서 하나 더 | 없음 |
| 사용자 경험 | PRIVATE 행사를 본 아티스트가 바로 지원한다. 드물게 "잠시 후 다시" | 같음 | 보이는 행사에 지원할 수 없다 |
| 구현량 | 격리 지정, `503` 변환, 동시성 테스트 | 잠금 쿼리 하나 더 | 적다 |

- 권장안이 이기는 관점: 정확성(한 스냅숏), 성능(등록자 대기가 짧음). 2026-12-12 지휘 세션이 H7을 (가)로 정했다.
- **등록자 쪽이 `40001`로 끝나지 않는 이유.** 직렬화 실패는 REPEATABLE READ 이상의 트랜잭션에서만 난다. 등록자의 수정·취소·삭제는 `READ COMMITTED` 그대로다. 지원 트랜잭션은 행사 행을 수정용으로 잠그지 않는다. INSERT 때 FK 검사와 삽입 가드가 `FOR KEY SHARE`를 잡을 뿐이다. 이 잠금은 등록자의 `FOR UPDATE`와 부딪혀 한쪽이 다른 쪽의 커밋을 기다린다. 기다린 쪽이 등록자면 `READ COMMITTED`라 최신 행으로 이어 간다. 기다린 쪽이 지원이면 REPEATABLE READ라 `40001`이 날 수 있고 `503 OFFER_BUSY`로 돌려준다.
- 06 결정 15의 원래 이유("쓰기 트랜잭션을 REPEATABLE READ로 바꾸면 등록자끼리의 동시 수정이 `40001`로 끝난다")는 등록자의 쓰기 트랜잭션 격리를 바꿀 때의 문제다. 지원은 등록자의 트랜잭션을 바꾸지 않으므로 해당하지 않는다.
- **스냅숏 뒤에 커밋된 행사 변경은 지원 쪽에서 걸러진다.** 등록자의 수정·취소·삭제는 행을 `FOR UPDATE`(JPA `PESSIMISTIC_WRITE`)로 잠근 채 고친다. 이 잠금은 지원 INSERT의 `FOR KEY SHARE`와 부딪히고, REPEATABLE READ 트랜잭션이 스냅숏 뒤에 고쳐진 행을 잠그려 하면 직렬화 실패(`40001`)다. 그래서 지원은 `503 OFFER_BUSY`로 끝나고, 다시 보내면 새 스냅숏에서 바뀐 행사로 판단한다. 이 성질은 등록자 쓰기의 잠금 방식에 기대므로 테스트로 지킨다("원칙을 지키는 테스트" 3행).
- 등록자 쪽이 `40001`로 끝나지 않는 성질은 두 장치에서 나온다. ① 등록자 쓰기는 READ COMMITTED다. ② 지원은 행사 행을 고치지 않는다. 테스트는 동시 실행 결과와 함께 두 장치를 따로 단언한다("원칙을 지키는 테스트" 2행).

### D8 잠금 순서와 교착

- 보내기가 잡는 `users` 잠금은 모두 `FOR SHARE`라 보내기끼리 서로 막지 않는다. 지원은 아티스트 → 등록자, 섭외 요청은 등록자 → 아티스트 순서지만 공유 잠금끼리라 교착이 생기지 않는다.
- 섭외 요청의 행사 행 `FOR UPDATE`는 등록자의 수정·취소·삭제와 같은 잠금이다. 같은 행사의 섭외 요청끼리는 차례로 처리된다. 섭외 요청 하나는 짧은 INSERT라 기다림이 짧다.
- 지원이 INSERT에서 잡는 행사 행 `FOR KEY SHARE`는 이 `FOR UPDATE`와 부딪힌다. 섭외 요청·행사 쓰기는 `users` 행을 공유 잠금으로만 잡고, 지원은 행사 행보다 `users` 행을 먼저 잡는다. 기다림이 한 방향으로만 생겨 고리가 없다.
- `users` 행을 막는 쪽은 상태를 바꾸는 쪽(정지·탈퇴)뿐이다. 탈퇴는 `users` 행을 바꾼 뒤 섭외 건 행을 `id` 순서로 잠근다(D16). 보내기는 두 당사자의 `users` 행을 먼저 공유 잠금으로 잡으므로, 그 사람의 탈퇴와 겹치면 한쪽이 끝날 때까지 기다린다. 탈퇴가 먼저 끝나면 보내기는 `ACTIVE`가 아닌 계정을 보고 `403`·`404`다(지원은 REPEATABLE READ라 `503`일 수 있다).
- 취소·거절은 섭외 건 행 하나만 `FOR UPDATE`로 잡는다. 보내기의 같은 쌍 확인(`FOR SHARE`)과 부딪히면 먼저 잡은 쪽이 끝난 뒤 다른 쪽이 이어 간다.
- 행사 삭제(H8)는 행사 행 `FOR UPDATE` → 섭외 건 EXISTS(잠금 없음)다. `users` 행을 잠그지 않는다.
- 그래도 `40P01`은 `503 OFFER_BUSY`로 바꾼다(관심 아티스트·댓글과 같다).

### D9 목록 페이지

| 관점 | (가) offset(00 §5) (권장) | (나) cursor(00 §5.1) |
|---|---|---|
| 정확성 | 넘기는 사이 새 섭외 건이 생기면 한 항목이 겹칠 수 있다 | 겹치지 않는다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 행사 하나·아티스트 한 명의 섭외 건은 수십 건이다. 인덱스가 정렬과 같아 차이가 없다 | 같음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 수천 건이 되면 cursor를 더한다(새 파라미터라 깨지지 않는 변경) | 처음부터 맞다 |
| 운영 부담 | `PageResponse`를 재사용한다 | cursor 인코딩과 검증을 새로 둔다 |
| 사용자 경험 | 전체 개수와 쪽 번호를 보여 줄 수 있다(우편함, 지원자 목록) | "더 보기"만 |
| 구현량 | 적다 | 많다 |

- 권장안이 이기는 관점: 사용자 경험(개수 표시), 운영 부담. 댓글처럼 계속 쌓이는 피드가 아니라 사람이 하나씩 처리하는 목록이다(관심 아티스트 D3-1과 같은 판단).

### D10 보이는 범위

- 상대 계정이 정지되거나 행사가 삭제되면 섭외 건을 지우지 않고 숨긴다. 관심 아티스트 D5와 같다. 정지가 풀리면 다시 보인다. "볼 수 없음" 자리 표시는 두지 않는다. 자리 표시는 상대가 정지됐다는 사실을 드러낸다.
- 숨은 섭외 건은 목록의 `totalElements`에도 세지 않는다. 개수와 항목이 어긋나면 화면이 빈 칸을 설명할 수 없다.
- 당사자가 아닌 사람에게 `404`, 당사자의 반대쪽 연산에 `403`인 이유: 당사자는 섭외 건이 있음을 이미 안다. 그래서 `403`이 새로 드러내는 것이 없고, 화면은 "보낸 쪽은 취소, 받은 쪽은 거절"을 버튼으로 나눠 보여 주면 된다.

### D11 행사 요약은 참조

| 관점 | (가) 지금의 행사 값 + `isEventUpdated` (권장) | (나) 보낼 때의 값을 복사 |
|---|---|---|
| 정확성 | 아티스트가 지금 일정·장소를 본다. 바뀌었다는 표시가 있다 | 보낸 때의 조건이 남지만 지금 행사와 다를 수 있다 |
| 보안 | 차이 없음 | 행사 값의 사본이 생겨 탈퇴(authentication/02 D8)·삭제 때 함께 비워야 한다 |
| 성능 | 목록에 행사 조인 하나 | 조인 없음 |
| 메모리 | 차이 없음 | 행마다 선택정보 10칸의 사본 |
| 확장성 | 수락(합의한 조건 고정)을 만들 때 그 Revision에 조건을 복사한다 | 수락을 설계하기 전에 복사 모양을 정한다 |
| 운영 부담 | 행사 칼럼 변경과 결합된다("넘기는 것") | 행사 변경과 무관하다 |
| 사용자 경험 | 행사가 바뀌면 바로 보인다 | 바뀐 것을 모르고 협의할 수 있다 |
| 구현량 | 적다 | 칼럼 10여 개 |

- 권장안이 이기는 관점: 정확성, 사용자 경험. 이번 섭외 건은 협의를 여는 요청이고, 조건을 고정하는 일은 수락이 맡는다.
- `isEventUpdated`는 추천 응답의 `isEventChanged`(02 §4.3, 03 §8.3)와 이름을 다르게 둔다. 추천은 추천에 쓰는 필드의 지문을 비교하고 값을 되돌리면 `false`다. 섭외 건은 행사의 `revision`을 비교해 이름·장소·선택정보·설명을 포함한 모든 수정과 취소에서 `true`가 되고, 되돌려도 `true`다. 아티스트는 장소와 선택정보가 바뀐 것도 알아야 하기 때문이다. 같은 이름에 다른 규칙을 두면 화면이 한쪽 규칙을 다른 쪽에 기대게 된다. 03 §3.5가 같은 내용으로 고친 수정에서 `revision`이 커지는지 약속하지 않으므로, 내용이 같아도 `true`일 수 있다.
- `BOOKING-059`와의 관계: SSOT는 Offer를 고치지 않고 Revision으로 관리한다. 이 ADR의 섭외 건은 자기 값(출연료·메시지·대상)을 바꾸지 않는다(결정 13). 행사 조건은 행사의 지금 값을 가리키고, 협의 중 행사가 바뀌면 `isEventUpdated`로 알린다. 합의할 조건을 Revision에 고정하는 일은 수락·Counter Offer 설계가 맡는다("넘기는 것").

### D13 출연료는 필수

| 관점 | (가) 필수 (권장) | (나) 선택(없으면 "협의") |
|---|---|---|
| 정확성 | `BOOKING-058`은 Performance Fee를 최소 항목으로 둔다. 화면 안내도 "출연료는 지원할 때 적고"다 | `APP-057`의 "포함될 수 있다"와 맞지만 섭외 요청과 규칙이 갈린다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | Counter Offer의 금액 비교(`BOOKING-059` 예)가 바로 된다 | 금액 없는 Revision을 다뤄야 한다 |
| 운영 부담 | 차이 없음 | 차이 없음 |
| 사용자 경험 | 받는 쪽이 금액을 보고 판단한다. 0원도 보낼 수 있다 | 금액을 따로 물어야 한다 |
| 구현량 | 차이 없음 | 차이 없음 |

- 권장안이 이기는 관점: 정확성, 사용자 경험.
- 메시지는 선택이다. 빈 메시지를 `400`으로 막는 댓글과 달리, 메시지 없이 금액만 보내는 요청도 뜻이 있다. 정규화 규칙(줄바꿈, 제어 문자, 공백, 길이)은 10 §3과 같게 둬 화면이 같은 입력 검사를 쓴다.

### D14 요청 한도

| 관점 | (가) 새 `OFFER` (권장) | (나) 기존 한도(`EVENT_CHANGE` 등)를 함께 씀 | (다) 없음 |
|---|---|---|---|
| 정확성 | 섭외 건만 센다 | 행사 수정과 섭외 건이 서로의 한도를 쓴다 | 차이 없음 |
| 보안 | 상대 목록에 쌓이는 반복 요청을 계정당 1시간 80건으로 묶는다 | 묶이지만 기준이 섞인다 | 반복 요청이 무제한이다 |
| 성능 | Redis 호출 1번(다른 한도와 같음) | 같음 | 없음 |
| 메모리 | 장애 때 메모리 버킷이 하나 더 생긴다 | 차이 없음 | 없음 |
| 확장성 | 숫자를 따로 고친다 | 함께 바뀐다 | 차이 없음 |
| 운영 부담 | 설정 2줄, 표 1행 | 없음 | 없음 |
| 사용자 경험 | 추천 결과를 보고 10~20명에게 연달아 보내는 흐름이 연달아 20건 안에 든다 | 행사를 고친 직후 보내기가 막힐 수 있다 | 차이 없음 |
| 구현량 | 상수 하나 | 없음 | 없음 |

- 권장안이 이기는 관점: 보안, 정확성.
- Redis 장애 때 `MEMORY_FALLBACK`인 이유: 요청 하나가 짧은 쓰기이고, 잘못 허용해도 피해가 상대 목록의 한 행이다. 외부 발송이나 비용이 없다.
- 취소·거절도 같은 한도를 쓴다. 모든 쓰기 API에 한도를 거는 기존 규칙(user_request_limit/00)을 따른다. 인기 행사의 지원 수십 건을 한 번에 거절하면 21번째부터 1분에 1건씩 된다(Consequences).

### D16 탈퇴 파기 (H5)

- 트리거 모양은 V31과 같다(`SET search_path = pg_catalog, pg_temp`, `%I`와 `TG_TABLE_SCHEMA`, `READ COMMITTED` 검사, 정렬 잠금 뒤 DELETE).
- authentication/02가 표마다 트리거를 두지 않은 이유는 advisory lock, 삭제 순서, 보존 조건을 트리거마다 나누면 잠금 순서를 대조하기 어렵다는 것이다(같은 ADR의 Rationale과 뺀 안). `offers`에는 셋 다 없다. advisory lock을 쓰지 않고, `offers`를 참조하는 표가 없고, 보존 조건이 없다. 트리거가 잡는 잠금은 탈퇴 절차가 이미 쥔 `users` 행 다음의 `offers` 행뿐이다. #428의 탈퇴 함수(V35 머리말)도 새 회원 표는 "이 함수 또는 V31처럼 자기 트리거"로 지운다고 적었고, V31(`saved_artists`)이 같은 길을 이미 쓴다.
- 섭외 건은 행 하나에 두 당사자가 있다. 탈퇴한 쪽이 아티스트든 등록자든 그 사람이 들어 있는 행을 모두 지운다. 남은 쪽의 목록에서도 사라진다. 상대가 탈퇴한 섭외 건을 남기면 탈퇴한 사람의 메시지·희망 출연료가 상대에게 계속 보이기 때문이다(`AUTH-162`).
- EVENT_PARTNER 탈퇴의 행사 소프트 삭제(authentication/02 D8)는 탈퇴 절차가 SQL로 하고 `EventService` 삭제를 거치지 않는다. 그래서 D17의 삭제 막기와 부딪히지 않는다.

### D17 삭제를 막는 섭외 건의 범위 (H8 세부)

| 관점 | (가) 등록자에게 보이는 섭외 건, 상태 무관 (권장) | (나) 진행 중(`SENT`)만 | (다) 숨은 것까지 모두 |
|---|---|---|---|
| 정확성 | ADR 02의 "Offer가 있는 행사는 삭제를 막고"를 그대로 따른다 | 끝난 섭외 건이 있는 행사는 지워져 상대의 기록이 사라진다 | 그대로 따른다 |
| 보안 | 차이 없음 | 차이 없음 | 등록자가 볼 수 없는 섭외 건(정지된 아티스트)이 있다는 사실이 `409`로 드러난다 |
| 성능 | 삭제에 EXISTS 1번(인덱스 + `users` 조인) | 같음 | EXISTS 1번 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 수락 뒤에도 같은 규칙을 쓴다 | 수락 뒤 규칙을 다시 정한다 | 같음 |
| 운영 부담 | 차이 없음 | 차이 없음 | 지울 수 없는 이유를 등록자가 화면에서 찾을 수 없다 |
| 사용자 경험 | 아티스트의 지원·받은 요청이 끝난 뒤에도 "행사 취소"로 남는다. 등록자는 그런 행사를 취소로 정리한다 | 등록자가 거절만 하면 지울 수 있다 | 등록자가 이유를 모른 채 막힌다 |
| 구현량 | 차이 없음 | 차이 없음 | 차이 없음 |

- **취소·거절된 섭외 건만 남은 행사도 지울 수 없게 한 이유**: 끝난 섭외 건도 상대의 목록에 남는 기록이라, 행사를 지우면 상대 쪽에서 말없이 사라지고 ADR 02가 삭제 대신 취소를 요구한 취지(상대가 "행사 취소"를 보게 함)가 깨진다.
- 숨은 섭외 건을 세지 않는 이유: 등록자가 볼 수도 처리할 수도 없는 행이 삭제를 막으면 화면에서 원인을 찾을 수 없고, 상대가 정지됐다는 사실이 드러난다.
- 삭제와 보내기가 겹칠 때: 삭제는 행사 행을 `FOR UPDATE`로 잠근 뒤 EXISTS를 본다.
  - 섭외 요청은 같은 `FOR UPDATE`를 먼저 잡으므로 둘은 차례로 처리된다. 섭외 요청이 먼저면 삭제는 새 섭외 건을 보고 `409`다. 삭제가 먼저면 섭외 요청은 삭제된 행사를 보고 `404 EVENT_NOT_FOUND`다.
  - 지원은 INSERT 때 `FOR KEY SHARE`를 잡고, 이 잠금은 삭제의 `FOR UPDATE`와 부딪힌다. 지원이 먼저면 삭제는 새 섭외 건을 보고 `409`다. 삭제가 먼저면 지원은 REPEATABLE READ에서 스냅숏 뒤에 고쳐진 행을 잠그게 되어 `503 OFFER_BUSY`이고, 다시 보내면 `404 EVENT_NOT_FOUND`다.
  - 삽입 가드도 행사가 삭제되지 않았는지 본다. 그래서 "섭외 건이 있는 삭제된 행사"가 생기지 않는다.
- 삭제 메서드 안에서 이 검사는 행사 행을 잠근 바로 뒤, 다른 정리(NSU-258이 더하는 도면 행 삭제 등)보다 먼저 한다. `409`면 아무것도 지우지 않는다.

## 설계 상세

### 요청 흐름

지원(`POST /api/v1/events/{eventId}/applications`, `@Transactional(isolation = REPEATABLE_READ)`):

1. 트랜잭션 전: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `403 ACCESS_DENIED`(역할, URL 규칙) → `400`(JSON 문법·타입, `ProblemDetail`) → `429 TOO_MANY_REQUESTS`(`OFFER`) → `400 INVALID_EVENT_ID`.
2. `SET LOCAL lock_timeout = '3s'`. 유틸리티 문장이라 스냅숏을 정하지 않는다.
3. `AccountWriteAccess.requireActive`(`users` 행 `FOR SHARE`). 아니면 `403 ACCESS_DENIED`. 이 문장이 트랜잭션의 스냅숏을 정한다.
4. `IdentityVerifications.isVerifiedArtist`. 아니면 `403 IDENTITY_VERIFICATION_REQUIRED`.
5. 아티스트 프로필이 있는지. 없으면 `403 PROFILE_REQUIRED`.
6. 본문 검증(`fee`, `message`). 틀리면 `400 VALIDATION_ERROR`.
7. `EventAccess.load(eventId, artistId, APPLY)`. 없음·삭제·판정 실패는 `404 EVENT_NOT_FOUND`, 상태는 `409 EVENT_CANCELLED`·`409 EVENT_ALREADY_STARTED`.
8. 등록자 `users` 행(`role = 'EVENT_PARTNER' AND status = 'ACTIVE'`, `FOR SHARE`). 아니면 `404 EVENT_NOT_FOUND`(등록자가 정지됐다는 사실을 드러내지 않는다).
9. 같은 쌍의 `SENT` 행(`FOR SHARE`). 있으면 `409 OFFER_ALREADY_EXISTS`.
10. 같은 쌍에서 내가 보낸 방향의 `REJECTED` 행. 있으면 `409 OFFER_REJECTED`.
11. INSERT. `event_revision`은 7번에서 읽은 행사의 `revision`이다. `23505`는 `409 OFFER_ALREADY_EXISTS`다.
12. `201`과 섭외 건.

- `40001`·`40P01`·`55P03`과 삽입 가드의 `23514`(제약 이름 `offers_insert_guard`)는 `503 OFFER_BUSY`다. 다른 `23514`는 `500`이다(코드 결함).

섭외 요청(`POST /api/v1/events/{eventId}/offers`, `READ COMMITTED`):

1. 트랜잭션 전 검사는 지원과 같다(역할은 EVENT_PARTNER).
2. `lock_timeout` → `requireActive`(`403 ACCESS_DENIED`) → 본문 검증(`artistId`, `fee`, `message`. `400 VALIDATION_ERROR`).
3. `EventAccess.load(eventId, partnerId, OFFER)`. 등록자면 행을 `FOR UPDATE`로 잠근다. PUBLIC 행사의 등록자가 아니면 `403 ACCESS_DENIED`, PRIVATE 행사의 등록자가 아니면 `404 EVENT_NOT_FOUND`, 상태는 `409`.
4. 대상 `users` 행(`role = 'ARTIST' AND status = 'ACTIVE'`, `FOR SHARE`). 아니면 `404 ARTIST_NOT_FOUND`.
5. 같은 쌍 확인과 INSERT는 지원의 9~12번과 같다.

취소·거절(`PUT /api/v1/offers/{offerId}/cancellation`·`rejection`, `READ COMMITTED`):

1. 트랜잭션 전: `401` → `403 DEMO_WRITE_NOT_ALLOWED` → `429 TOO_MANY_REQUESTS` → `400 INVALID_OFFER_ID`. 본문이 없어 JSON 단계가 없다.
2. `lock_timeout` → `requireActive`(`403 ACCESS_DENIED`).
3. 섭외 건 행을 `FOR UPDATE OF o`로 읽는다. 조건은 호출자가 당사자이고, 행사가 삭제되지 않았고, 두 당사자가 `ACTIVE`인 것이다. 없으면 `404 OFFER_NOT_FOUND`.
4. 취소는 보낸 쪽, 거절은 받은 쪽만 한다. 아니면 `403 ACCESS_DENIED`.
5. 이미 같은 상태면 `204`(UPDATE 없음). 다른 끝 상태면 `409 OFFER_ALREADY_CLOSED`.
6. `UPDATE offers SET status = ..., closed_at = now()` → `204`.

등록자 목록(`GET /api/v1/events/{eventId}/offers`, `readOnly`, `REPEATABLE READ`):

1. `401` → `403 ACCESS_DENIED`(역할) → `400 INVALID_EVENT_ID` → `400 VALIDATION_ERROR`(`initiator`·`page`·`size`).
2. `EventAccess.load(eventId, partnerId, OFFER_LIST)`. `404`·`403`은 섭외 요청과 같고 상태는 보지 않는다. 호출자 계정 상태는 보지 않는다(18 목록과 같다).
3. 페이지와 개수를 읽는다(아래 SQL). 아티스트 카드(`ArtistProfiles`), Trust Profile(`TrustProfileQueryService`), 이미지 키를 같은 트랜잭션에서 일괄로 읽는다.
4. 트랜잭션이 끝난 뒤 이미지 주소를 서명한다(16 §5).

아티스트 목록(`GET /api/v1/me/offers`, `readOnly`, `REPEATABLE READ`):

1. `401` → `403 ACCESS_DENIED`(역할) → `400 VALIDATION_ERROR`(`initiator`·`eventId`·`page`·`size`).
2. 섭외 건과 행사 요약을 조인 한 번으로 읽고 개수를 센다. 호출자 계정 상태는 보지 않는다.

행사 삭제(`DELETE /api/v1/events/{eventId}`, `EventService`의 삭제 메서드만 바뀐다):

1. `EventAccess.load(eventId, partnerId, DELETE)`(행 `FOR UPDATE`). 그대로다.
2. 새로 더함: `HasOffers.exists(eventId)`가 참이면 `409 EVENT_HAS_OFFERS`.
3. 소프트 삭제. 그대로다.

### 타입 스케치

이름은 구현 세션이 `api-and-interface-design`으로 정한다. 모양만 적는다.

```java
// com.nsu.capstone.offer.domain
public enum OfferInitiator { ARTIST, EVENT_PARTNER }
public enum OfferStatus { SENT, CANCELLED, REJECTED }

// 검증을 마친 입력. 정수 규칙은 03 §3.1, 메시지 정규화는 10 §3(UserText)
public record OfferTerms(long fee, String message) { }

// com.nsu.capstone.offer.application
public class OfferService {
    public OfferView apply(UUID artistId, UUID eventId, ApplicationRequest body);     // REPEATABLE READ
    public OfferView offer(UUID partnerId, UUID eventId, DirectOfferRequest body);    // READ COMMITTED
    public void cancel(UUID userId, UUID offerId);
    public void reject(UUID userId, UUID offerId);
}

public class OfferQueryService {
    public PageResult<EventOfferItem> listForEvent(UUID partnerId, UUID eventId, OfferInitiator initiator, int page, int size);
    public PageResult<MyOfferItem> listMine(UUID artistId, OfferInitiator initiator, UUID eventId, int page, int size);
}

// com.nsu.capstone.event.application. 행사 모듈이 묻는 질문이고 offers 모듈이 구현한다(CanViewPrivateEvent와 같은 방향)
public interface HasOffers {
    /** 등록자에게 보이는 섭외 건(아티스트가 ACTIVE)이 상태와 관계없이 있는지 */
    boolean exists(UUID eventId);
}
```

- 메시지 정규화는 `UserText`에 여러 줄 선택 입력 메서드 하나를 더해 쓴다(`requiredMultiline`의 규칙 + 보이는 글자가 없으면 `null`). NUL·제어 문자는 비어 보이는 값이어도 `400`이다.
- 섭외 건 `id`는 다른 표처럼 `UuidV7Generator`로 만든다.

### 모듈 지도

| 패키지 | 맡는 것 |
|---|---|
| `offer.domain` | 상태·보낸 쪽 enum, 입력 값 |
| `offer.application` | 보내기·취소·거절(`OfferService`), 목록(`OfferQueryService`), `HasOffers` 구현 |
| `offer.repository` | `JdbcClient` SQL(관심 아티스트와 같은 방식) |
| `offer.presentation` | 컨트롤러 둘(행사 아래 경로, `/me/offers`·`/offers`), 요청·응답 DTO |
| `event.application` | `EventAccess` 연산 3개, `HasOffers` 포트, `EventService` 삭제 메서드 |

- offers는 event·identity·verification·artist·trust·profileimage·global을 쓴다. event는 offers를 모른다(`HasOffers`만 안다).

### 바뀌는 파일

| 파일 | 바꾸는 것 | 처음 만든 사람 | 나눔 |
|---|---|---|---|
| `db/migration/V37__offers.sql`(새) | 표, 인덱스, 가드, 탈퇴 트리거 | 이 PR | |
| `offer/**`(새) | 위 모듈 지도 | 이 PR | |
| `event/application/EventAccess.java`, `EventAccessTest.java` | 연산 3개, 판정 조건 | 김동엽 | 이 세션(지휘 허용) |
| `event/application/HasOffers.java`(새) | 포트 | 이 PR | |
| `event/application/EventService.java` | 삭제 메서드만 | 김동엽 | 나머지는 design-nsu-257 |
| `global/text/UserText.java` | 메서드 하나 추가 | 김동엽 | |
| `global/exception/ErrorCode.java` | 새 code 7개(줄 추가) | 강석윤 님 | 다른 사람 파일 |
| `identity/config/SecurityConfig.java` | 역할 규칙 2개(줄 추가) | 강석윤 님 | 다른 사람 파일 |
| `global/requestlimit/RequestBudget.java`, `config/user-request-limit.properties` | `OFFER`(줄 추가) | 김동엽 | #428과 같은 줄 근처 |
| `lombok-style-files.txt`, `OpenApiDocsIntegrationTest.java` | 새 파일 목록, operation 수 | 김동엽 | |
| `docs/api/22_offers.md`(새), 이 ADR(새) | 계약, 결정 | 이 PR | |
| `docs/api/03_events.md` | §0 두 줄, §4 한 문장(323행), §5.6 한 줄, §9 오류 표 한 행과 검사 순서 표 "삭제" 행 | 김동엽 | 나머지는 257. §4 296행은 #389가 고치는 줄과 붙어 고치지 않는다 |
| `docs/api/00_conventions.md` | §10.1 태그 | 김동엽 | #428도 같은 줄 |
| ADR event_management/06, 04, user_request_limit/00 | 결정 15, 판정 연산 한 문장(04), 한도 표 | 김동엽 | |

- 새 code: `INVALID_OFFER_ID`(400), `OFFER_NOT_FOUND`(404), `OFFER_ALREADY_EXISTS`(409), `OFFER_REJECTED`(409), `OFFER_ALREADY_CLOSED`(409), `EVENT_HAS_OFFERS`(409), `OFFER_BUSY`(503).

### 마이그레이션 스케치 (V37)

```sql
SET LOCAL lock_timeout = '3s';

CREATE TABLE offers (
    id               UUID        NOT NULL,
    event_id         UUID        NOT NULL REFERENCES events (id),
    event_partner_id UUID        NOT NULL REFERENCES users (id),
    artist_id        UUID        NOT NULL REFERENCES users (id),
    initiator        VARCHAR(20) NOT NULL,
    status           VARCHAR(20) NOT NULL,
    fee              BIGINT      NOT NULL,
    message          TEXT,
    event_revision   BIGINT      NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at        TIMESTAMPTZ,
    CONSTRAINT offers_pkey PRIMARY KEY (id),
    CONSTRAINT ck_offers_initiator CHECK (initiator IN ('ARTIST', 'EVENT_PARTNER')),
    CONSTRAINT ck_offers_status CHECK (status IN ('SENT', 'CANCELLED', 'REJECTED')),
    CONSTRAINT ck_offers_fee CHECK (fee BETWEEN 0 AND 1000000000),
    CONSTRAINT ck_offers_message CHECK (message IS NULL OR char_length(message) BETWEEN 1 AND 1000),
    CONSTRAINT ck_offers_event_revision CHECK (event_revision >= 0),
    CONSTRAINT ck_offers_closed_at CHECK ((status = 'SENT') = (closed_at IS NULL)),
    CONSTRAINT ck_offers_parties CHECK (event_partner_id <> artist_id)
);

-- 같은 쌍의 진행 중 섭외 건은 하나(D4)
CREATE UNIQUE INDEX offers_one_sent_per_pair ON offers (event_id, artist_id) WHERE status = 'SENT';
-- 등록자 목록과 아티스트 목록의 정렬(D9)
CREATE INDEX offers_event_created_idx ON offers (event_id, created_at DESC, id DESC);
CREATE INDEX offers_artist_created_idx ON offers (artist_id, created_at DESC, id DESC);
-- 등록자 탈퇴 파기(D16)
CREATE INDEX offers_event_partner_idx ON offers (event_partner_id);
```

- 삽입 가드(`BEFORE INSERT`, V31과 같은 `SET search_path = pg_catalog, pg_temp`·`%I`·`TG_TABLE_SCHEMA`):
  - 등록자 `users` 행이 `EVENT_PARTNER`·`ACTIVE`(`FOR SHARE`), 아티스트 `users` 행이 `ARTIST`·`ACTIVE`(`FOR SHARE`).
  - `events` 행이 `id = NEW.event_id AND event_partner_id = NEW.event_partner_id AND deleted_at IS NULL`(`FOR KEY SHARE`).
  - `NEW.status = 'SENT' AND NEW.closed_at IS NULL`.
  - 아니면 `RAISE ... USING ERRCODE = 'check_violation', CONSTRAINT = 'offers_insert_guard'`.
- 변경 가드(`BEFORE UPDATE`): `OLD.status = 'SENT'`, `NEW.status IN ('CANCELLED', 'REJECTED')`, `NEW.closed_at IS NOT NULL`, 나머지 열은 `OLD`와 같다. 아니면 `check_violation`(`offers_update_guard`).
- 탈퇴 트리거(`AFTER UPDATE OF status ON users`, `WHEN (NEW.status = 'WITHDRAWN' AND OLD.status IS DISTINCT FROM 'WITHDRAWN')`):
  - `READ COMMITTED`가 아니면 예외(V31과 같은 문구 형식).
  - `SELECT 1 FROM offers WHERE event_partner_id = $1 OR artist_id = $1 ORDER BY id FOR UPDATE` 뒤 같은 조건으로 DELETE.
- 롤백: 새 표와 트리거만 더한다. 되돌릴 때는 탈퇴 트리거 → 가드 → 표 순서로 지운다(섭외 건 데이터는 함께 사라진다). 기존 표의 열·제약은 바꾸지 않는다.

### SQL 스케치

```sql
-- HasOffers: 등록자에게 보이는 섭외 건이 있는지(D17). 행사 행은 부른 쪽이 이미 FOR UPDATE로 잠갔다
SELECT EXISTS (
    SELECT 1 FROM offers o
    JOIN users a ON a.id = o.artist_id AND a.status = 'ACTIVE'
    WHERE o.event_id = :eventId);

-- 등록자 목록. 행사는 EventAccess가 읽었으므로 isEventUpdated는 그 revision과 비교한다
SELECT o.id, o.artist_id, o.initiator, o.status, o.fee, o.message, o.event_revision, o.created_at, o.closed_at
FROM offers o
JOIN users a ON a.id = o.artist_id AND a.status = 'ACTIVE'
WHERE o.event_id = :eventId AND (CAST(:initiator AS TEXT) IS NULL OR o.initiator = :initiator)
ORDER BY o.created_at DESC, o.id DESC
LIMIT :size OFFSET :offset;

-- 아티스트 목록. 행사 요약을 같은 문장에서 읽는다
SELECT o.*, e.name, e.status, e.visibility, e.start_at, e.end_at, e.performance_minutes, e.region_code, e.venue,
       e.revision, /* 03 §3.4 선택정보 10칸 */ ...
FROM offers o
JOIN events e ON e.id = o.event_id AND e.deleted_at IS NULL
JOIN users p ON p.id = o.event_partner_id AND p.status = 'ACTIVE'
WHERE o.artist_id = :artistId
  AND (CAST(:initiator AS TEXT) IS NULL OR o.initiator = :initiator)
  AND (CAST(:eventId AS UUID) IS NULL OR o.event_id = :eventId)
ORDER BY o.created_at DESC, o.id DESC
LIMIT :size OFFSET :offset;
```

- 개수는 같은 조건의 `count(*)`다. 같은 `REPEATABLE READ` 트랜잭션이라 목록과 개수가 한 시점이다.
- 선택 조건은 위처럼 하나의 문장으로 쓰거나 조건별 문장으로 나눈다. 구현 세션이 `EXPLAIN`으로 인덱스를 쓰는 쪽을 고른다.

### API 계약 검토

2026-12-12 `api-and-interface-design` 스킬로 계약 22 초안을 검토했다. 고친 것:

| 지적 | 고친 곳 |
|---|---|
| 응답 필드 `isEventChanged`가 추천 응답의 같은 이름 필드(03 §8.3, 지문 비교, 되돌리면 `false`)와 규칙이 달랐다. 같은 이름에 다른 규칙을 두면 화면이 한쪽 규칙을 다른 쪽에 기댄다 | 이름을 `isEventUpdated`로 바꾸고 D11과 계약 §2.4에 차이를 적었다 |
| 오류 code `OFFER_NOT_PENDING`의 "pending"이 상태 값(`SENT`)과 응답 필드(`closedAt`) 어느 쪽 말과도 달랐다 | `OFFER_ALREADY_CLOSED`로 바꿨다 |
| `closedAt`을 "취소·거절한 시각"으로만 적으면 수락 상태를 더할 때 뜻을 고쳐야 한다 | "섭외 건이 끝난 시각, 지금은 취소·거절"로 적었다 |
| `…/events/{eventId}/offers`에서 `GET`은 두 종류를 돌려주고 `POST`는 섭외 요청만 만든다는 것이 계약에 드러나지 않았다 | 계약 §1에 한 줄 더했다. 경로는 D3 그대로다 |

확인하고 바꾸지 않은 것:

- 요청·응답 모양: 여섯 엔드포인트 모두 계약 §2·§3·§4에 있다. 응답 모양은 엔드포인트마다 하나이고 조건에 따라 바뀌지 않는다.
- 오류 형식: ADR-007의 `{code, message}` 하나다. `ProblemDetail`은 00 §8이 정한 예외(JSON 문법·타입)뿐이다.
- 검증 위치: 컨트롤러 경계에서 한다. 쿼리 파라미터는 문자열로 받아 `400 VALIDATION_ERROR`로 끝낸다(03 §6, 15 §3.2).
- 페이지: 두 목록 모두 00 §5의 offset 페이지다.
- 이름: 경로는 kebab-case 복수 명사, 상태 변경은 하위 자원 `PUT`(00 §2), 필드는 camelCase, 불리언은 `is` 접두사, enum은 UPPER_SNAKE다. `initiator` 값은 역할 이름과 같다.
- 다시 보내기: 보내기 둘은 멱등 키가 없다. 같은 쌍의 진행 중 섭외 건은 부분 유일 인덱스가 한 번에 하나만 남기므로, 다시 보낸 요청은 `409 OFFER_ALREADY_EXISTS`로 끝나고 행이 늘지 않는다. 취소·거절은 같은 상태면 `204`다(계약 §6).
- 드러내는 정보: 응답에 등록자 식별자와 연락처가 없다(결정 18). 당사자가 아닌 사람과 숨은 섭외 건은 `404`로 감춘다.
- 깨지는 변경: 03의 삭제가 `409 EVENT_HAS_OFFERS`를 새로 낸다. 섭외 건이 지금까지 없어 기존 행사에는 영향이 없고, 화면(`events-api.js`)은 모르는 code를 기본 안내로 보여 준다. 안내 문구는 프론트 요청에 넣었다. `status` enum은 값이 더해질 수 있다고 적었다(00 §3).

## 원칙을 지키는 테스트

동작마다 테스트 하나를 먼저 쓴다(`tdd`). 아래 원칙은 문서로만 두지 않고 테스트로 지킨다. "변이 확인"은 구현 세션이 그 장치를 잠깐 깨서 테스트가 실패하는지 본 뒤 되돌리는 것이다.

| # | 원칙 | 테스트 | 변이 확인 |
|---|---|---|---|
| 1 | 판정을 통과하지 못한 아티스트의 지원은 상세 조회와 같은 `404`다(H7, 결정 6) | HTTP 통합: 조건에 맞지 않는 `VERIFIED_ARTIST`가 PRIVATE 행사에 지원하면 `404 EVENT_NOT_FOUND`이고, 없는 행사에 지원한 응답과 상태·본문이 같다. 행이 생기지 않는다. 같은 아티스트의 상세 조회도 `404`다. 판정 창구만 예외를 던지게 해도 같은 `404`다. 조건에 맞는 아티스트는 `201`이다 | 지원 경로가 판정을 건너뛰게 하면(`APPLY`를 판정 조건에서 빼기) `201`이 되어 실패 |
| 2 | 등록자 수정과 지원이 동시에 와도 등록자 쪽이 `40001`로 끝나지 않는다(H7, D7) | PostgreSQL 통합, 두 순서. (가) 지원이 INSERT 뒤 커밋 전에 멈춘 동안 등록자 수정을 보내면, 수정은 지원이 끝날 때까지 기다린 뒤 `200`이다. (나) 등록자 수정이 행을 고친 뒤 커밋 전에 멈춘 동안 지원을 보내면, 수정은 `200`, 지원은 `503 OFFER_BUSY`다. 두 순서 모두 등록자 응답에 `40001`·`503`이 없다. 장치 단언 두 개를 따로 둔다. ① 등록자의 수정·취소·삭제 트랜잭션 안에서 `SHOW transaction_isolation`이 `read committed`다. ② 지원 요청이 보낸 SQL에 `events`의 `FOR UPDATE`·`FOR NO KEY UPDATE`·`UPDATE`가 없다(문장 기록) | 지원 경로에 행사 행 `FOR UPDATE`를 더하면 ②가, 등록자 쓰기를 REPEATABLE READ로 바꾸면 ①이 실패 |
| 3 | 스냅숏 뒤에 커밋된 행사 취소·삭제는 지원을 막는다(D7) | PostgreSQL 통합: 지원이 행사를 읽은 뒤 INSERT 전에, 실제 `EventService`의 취소를 다른 트랜잭션으로 커밋하면 지원은 `503 OFFER_BUSY`이고 행이 없다. 다시 보내면 `409 EVENT_CANCELLED`다. 삭제도 같고 다시 보내면 `404 EVENT_NOT_FOUND`다. 끼워 넣기는 06 "같은 스냅숏" 테스트처럼 테스트 빈에서 한다 | 지원 격리를 READ COMMITTED로 바꾸면 취소 경우가 `201`이 되어 실패 |
| 4 | 같은 쌍의 진행 중 섭외 건은 하나다(결정 4) | PostgreSQL 통합: 같은 아티스트의 지원 두 건, 같은 쌍의 지원과 섭외 요청을 동시에 보내면 하나만 `201`이고 나머지는 `409 OFFER_ALREADY_EXISTS`다. 행은 하나다 | 부분 유일 인덱스를 빼면 실패 |
| 5 | 상대가 거절한 방향으로는 다시 보낼 수 없고, 거절과 겹쳐도 거절 뒤 상태로 답한다(D4-1) | 통합: 거절 뒤 같은 방향은 `409 OFFER_REJECTED`, 반대 방향은 `201`, 자기가 취소한 뒤 같은 방향은 `201`이다. PostgreSQL 통합: 거절이 섭외 건 행을 잠근 채 커밋 전에 멈춘 동안 같은 방향의 섭외 요청을 보내면, 거절이 끝난 뒤 `409 OFFER_REJECTED`이고 새 행이 없다 | 같은 쌍 확인에서 `FOR SHARE`를 빼면 `409 OFFER_ALREADY_EXISTS`가 되어 실패 |
| 6 | 섭외 건이 있는 행사는 지울 수 없다(H8, D17) | HTTP 통합: 보이는 섭외 건이 `SENT`·`CANCELLED`·`REJECTED` 중 무엇이든 등록자의 삭제는 `409 EVENT_HAS_OFFERS`이고 행사가 남는다. 같은 행사의 취소는 된다. 아티스트가 정지돼 숨은 섭외 건만 있으면 삭제는 `204`다. PostgreSQL 통합: 섭외 요청이나 지원이 INSERT 뒤 커밋 전에 멈춘 동안 삭제를 보내면 삭제는 기다린 뒤 `409`다. 삭제가 먼저 커밋되면 섭외 요청은 `404 EVENT_NOT_FOUND`, 지원은 `503 OFFER_BUSY`이고 다시 보내면 `404`다 | 삭제 메서드에서 포트 호출을 빼면 실패. 포트 SQL에서 `ACTIVE` 조건을 빼면 숨은 섭외 건 경우가 실패 |
| 7 | 숨은 섭외 건은 보이지도, 세지도, 바뀌지도 않는다(D10) | HTTP 통합: 아티스트를 정지하면 등록자 목록의 항목과 `totalElements`에서 빠지고 등록자의 거절은 `404 OFFER_NOT_FOUND`다. 정지를 풀면 원래 자리로 돌아온다. 등록자를 정지하면 아티스트 목록에서 같다. 숨은 섭외 건만 있던 행사를 지운 뒤 정지를 풀어도 아티스트 목록에 나오지 않는다 | 목록 SQL에서 `ACTIVE` 조인이나 `deleted_at` 조건을 빼면 실패 |
| 8 | 탈퇴하면 그 사람의 섭외 건이 같은 트랜잭션에서 지워진다(H5, D16) | PostgreSQL 통합: 아티스트·등록자를 각각 `WITHDRAWN`으로 바꾸면 그 사람이 보낸 것과 받은 것이 모두 지워지고 다른 사람들의 섭외 건은 남는다. REPEATABLE READ 트랜잭션에서 바꾸면 예외다. `users_keep_withdrawn` 때문에 되돌릴 수 없으므로 테스트마다 새 사용자를 쓴다 | 트리거를 빼면 실패 |
| 9 | DB가 마지막 방어선이다(결정 15) | PostgreSQL 통합(SQL 직접): 정지된 아티스트, 삭제된 행사, 등록자 불일치, `SENT`가 아닌 새 행의 INSERT는 `23514`(`offers_insert_guard`)다. `fee`·`message`·당사자를 바꾸는 UPDATE와 `REJECTED` → `SENT`는 `23514`(`offers_update_guard`)다. 같은 쌍의 두 번째 `SENT`는 `23505`다 | 가드 조건을 하나씩 빼면 해당 경우가 실패 |
| 10 | 판정은 `VIEW`·`APPLY`에서만 돈다(06 결정 15) | 단위 `EventAccessTest`: `VIEW`·`APPLY`가 아닌 연산은 PRIVATE·PUBLIC 모두 포트를 부르지 않는다(`verifyNoInteractions`). `APPLY`는 등록자에게는 부르지 않고 다른 사람에게는 부르며, 판정 실패와 예외는 `404`다. 행을 잠그는 연산은 모두 등록자 연산이다(기존 불변식 테스트가 `OFFER`도 돈다). `OFFER_LIST`는 행사 상태를 보지 않는다 | `APPLY`를 판정 조건에서 빼거나 `OFFER`를 넣으면 실패 |
| 11 | 행사 모듈은 offers 모듈을 모른다(결정 17) | 단위(`global.codestyle`): `com/nsu/capstone/event/**`의 Java 소스에 `com.nsu.capstone.offer` import가 없다(주석 제외) | `EventService`가 offers 클래스를 import하면 실패 |
| 12 | 응답과 로그에 연락처, 출연료·메시지가 새지 않는다(결정 18) | HTTP 통합: 두 목록 항목의 필드 집합이 계약 22와 같다(이메일·휴대폰·등록자 식별자 없음). 단위: `503` WARN에 SQLSTATE만 있고, 테스트가 넣은 메시지 문구와 출연료가 로그 어디에도 없다. `LogSafetyChecker`는 새 파일도 검사한다(목록 없이 전체) | 응답 DTO에 필드를 더하거나 로그에 본문을 넣으면 실패 |
| 13 | 요청 한도 `OFFER`는 쓰기 넷이 함께 쓰고 목록은 쓰지 않는다(D14) | 통합: 지원·섭외 요청·취소·거절을 섞어 연달아 20건을 보내면 21번째가 `429`이고 `Retry-After`가 있다. 목록은 한도를 쓰지 않는다 | 한 경로에서 한도를 빼면 실패 |
| 14 | 행사 요약은 지금 값이고, 바뀌었으면 알린다(D11) | 통합: 보낸 뒤 등록자가 행사를 고치면 두 목록의 `isEventUpdated`가 `true`이고 아티스트 목록의 요약은 고친 값이다. 고치지 않으면 `false`다 | `event_revision` 저장을 빼면 실패 |

- 계약 22의 오류 표·검사 순서·예시는 계약 22 "테스트 기준"대로 테스트한다. 위 표는 그중 설계 원칙만 모았다.
- 동시성 테스트는 Testcontainers PostgreSQL에서 돈다. 잠금 대기는 `pg_stat_activity`의 `wait_event_type = 'Lock'`으로 확인한 뒤 다음 단계로 간다(시간으로 기다리지 않는다).

## 외부 API 검토

외부 API 검토: 해당 없음. 지원과 섭외 요청은 우리 DB 안의 기록이고 외부 데이터나 서비스가 필요 없다. 상대에게 알리는 발송(문자·메일)은 이번 범위 밖이다(Excluded).

## Consequences

좋아지는 것:

- 아티스트가 행사에 지원하고, 등록자가 아티스트에게 섭외 요청을 보낸다. 양쪽이 자기 목록에서 확인하고 취소·거절한다. 화면의 "섭외 요청" 탭과 "이 행사에 지원하기" 버튼을 서버에 연결할 수 있다.
- ADR event_management/02의 "Offer가 있는 행사는 삭제를 막고 취소만 허용한다"가 적용된다.
- 수락·Counter Offer를 만들 때 같은 표에 상태와 Revision을 더하면 된다.

감수하는 것:

- 등록자의 행사 수정·취소·삭제가 진행 중인 지원(INSERT의 `FOR KEY SHARE`)이 끝날 때까지 기다릴 수 있다. 지원 트랜잭션은 짧은 INSERT 하나다.
- 같은 행사의 섭외 요청끼리, 섭외 요청과 등록자의 행사 쓰기는 차례로 처리된다(행사 행 `FOR UPDATE`).
- 지원은 등록자의 행사 변경이나 상대의 거절·취소와 겹치면 `503 OFFER_BUSY`로 끝날 수 있다. 다시 보내면 그때의 상태로 답한다.
- 섭외 건이 하나라도 생긴 행사는 지울 수 없고 취소만 된다. 화면이 `409 EVENT_HAS_OFFERS`를 안내해야 한다(프론트 요청).
- 인기 행사의 지원을 한꺼번에 거절하면 21번째부터 1분에 1건씩 된다(D14).
- 상대에게 알림이 가지 않는다. 상대는 목록을 열어야 새 섭외 건을 안다.
- 메시지에 연락처 같은 개인정보가 담길 수 있고, 탈퇴 전까지 보관한다. 보관 기간은 개인정보처리방침 작업(NSU-165·NSU-133)이 정한다.
- offset 페이지라 넘기는 사이 새 섭외 건이 생기면 항목이 겹칠 수 있다(00 §5).
- `isEventUpdated`는 `revision` 비교라 같은 내용으로 고친 수정에도 `true`일 수 있다.
- 아티스트 목록 SQL이 `events` 칼럼을 직접 읽는다. 행사 칼럼의 이름이나 뜻이 바뀌면 이 쿼리도 고친다("넘기는 것").

## Excluded

| 뺀 것 | 이유 |
|---|---|
| 알림(앱·문자·메일) | 알림 기능이 없다. `NOTIFY-093`은 Event 지원·Offer 알림을 둔다. 외부 발송은 따로 HIGH 설계가 든다 |
| DM·채팅 | DM(`DM-060`, Event·Offer와 연결)은 DM 설계가 맡는다. 그 전에는 메시지 칸으로 연락처를 전할 수 있다(`DM-060`이 외부 연락처 공유를 허용한다) |
| 수락(매칭 성사), Counter Offer(Revision), 계약·정산 | H3. 조건 고정, 행사 상태 전이와 함께 설계한다 |
| 행사 상태 전이(`DOMAIN-108`의 `MATCHING`·`NEGOTIATING`·`MATCHED`) | 수락이 없어 행사 상태를 바꿀 일이 없다 |
| 추천·Trust Profile·Eligibility에 섭외 건 쓰기 | SSOT가 정한 지표가 없다. 쓰려면 신뢰도 설계를 먼저 거친다 |
| 관련 작업물(Work)·추가 조건 칸 | `BOOKING-058` 최소 항목은 행사 요약과 출연료로 채운다. 나머지는 메시지로 전한다 |
| 아티스트 쪽 항목에 등록자 정보(이름·프로필) 담기 | 등록자 프로필 열람 API가 없다. 아티스트는 행사 단위로 판단한다 |
| 여러 행사를 모은 등록자 목록 | 화면이 행사별 지원자 목록이다(H2). 필요하면 경로를 더한다(깨지지 않는 변경) |
| 상태 필터(`status=`) | 목록이 짧다. 필요하면 파라미터를 더한다(깨지지 않는 변경) |
| 멱등 키(`Idempotency-Key`) | 같은 쌍의 진행 중 섭외 건이 하나라 다시 보내도 `409`로 끝나고 행이 늘지 않는다(결정 4) |
| cursor 페이지 | D9 |
| `EXPIRED`(기한 만료) | 기한 규칙이 없다. 시작한 행사에는 보낼 수 없다(결정 6) |
| 섭외 건 하나 조회 API, `201`의 `Location` | 화면은 목록에서 고른다. 없는 자원을 가리키는 `Location`은 두지 않는다 |
| 행사 상세 응답의 "지원함" 필드 | 03 본문은 NSU-257 범위다. `GET /api/v1/me/offers?eventId=`로 안다(결정 9) |
| 행사 취소 때 섭외 건 자동 종료 | 행사 상태는 요약으로 보인다(결정 2). 종료 규칙은 수락 설계와 함께 정한다 |
| 닫힌 섭외 건의 보관 기간·자동 삭제 | 개인정보처리방침(NSU-165·NSU-133)이 정한다. 그때까지는 탈퇴 때 지운다 |
| 패키지 의존 검사 도구(ArchUnit 등) | 06·04와 같다. 의존성을 더하지 않고 소스 검사 테스트 하나로 지킨다("원칙을 지키는 테스트" 11행) |
| 외부 공개 API | 해당 없음 |

## Reused

| 쓰는 것 | 어디에 |
|---|---|
| `AccountWriteAccess.requireActive` | 호출자 계정 확인과 `users` 행 `FOR SHARE` |
| `IdentityVerifications.isVerifiedArtist` | 지원 자격(H4) |
| `ArtistProfiles` | 지원 자격(프로필 유무), 등록자 목록의 아티스트 카드 |
| `TrustProfileQueryService` | 등록자 목록의 Trust Profile(18과 같은 일괄 조회) |
| `ProfileImages` | 카드 이미지 서명 주소(트랜잭션 뒤) |
| `PageResponse`(`event.presentation.dto`) | 두 목록 응답 |
| `EventAccess` | 행사 읽기, PRIVATE 판정, 등록자 잠금(연산 셋 추가) |
| `MyEventController`의 `page`·`size` 검사 | 목록 파라미터 |
| `UserRequestLimit`·`RequestBudget` | 새 한도 `OFFER` |
| `UserText` | 메시지 정리(여러 줄 선택 입력 메서드 하나 추가) |
| `UuidV7Generator` | 섭외 건 `id` |
| V31의 트리거 모양(`search_path` 고정, `%I`, `TG_TABLE_SCHEMA`, READ COMMITTED 확인) | 가드와 탈퇴 트리거 |
| `StatementCountingConfiguration` | 목록의 문장 수 테스트 |

재사용하지 않은 것:

- `CommunityAuthors.requireWriter`: 같은 세 검사(계정, 본인확인, 프로필)를 하지만 커뮤니티 글쓰기 자격이다. 커뮤니티 규칙이 바뀌면 지원 자격이 함께 바뀌므로, 지원은 같은 부품을 직접 부른다.
- `ArtistWriteAccess.require`: 호출자 자신을 확인하는 창구라 실패가 `403 ACCESS_DENIED`다. 섭외 요청의 대상은 `404 ARTIST_NOT_FOUND`여야 한다(18 저장과 같다).

## Rejected Alternatives

- **지원과 섭외 요청을 두 표로**: D1.
- **행사 취소·시작을 섭외 건 상태로 옮기기**: D2. 행사 상태와 섭외 건 상태가 두 곳에 생겨 어긋날 수 있다.
- **지원을 READ COMMITTED로 두기**: 행사와 판정 데이터를 다른 시점에 읽고, 스냅숏 뒤에 취소된 행사에도 지원이 들어간다(D7, 테스트 3행).
- **지원도 행사 행을 `FOR UPDATE`로 잠그기**: 등록자가 아닌 사람이 등록자의 행을 잠그게 된다(06 결정 7이 없앤 것). 등록자 쓰기가 지원을 기다린다.
- **섭외 요청은 잠그지 않고 삽입 가드에만 맡기기**: 가드는 행사 상태를 보지 않아 막 취소된 행사에 섭외 요청이 들어갈 수 있다(결정 8).
- **거절 뒤 다시 보내기를 막지 않기, 그 쌍을 영구히 막기**: D4-1.
- **cursor 페이지**: D9.
- **보낼 때의 행사 값을 복사**: D11.
- **출연료 선택**: D13.
- **기존 한도를 함께 쓰기, 한도 없음**: D14.
- **진행 중인 섭외 건만 삭제를 막기, 숨은 섭외 건까지 세기**: D17.

## 넘기는 것

| 일 | 어디서 | 상태 |
|---|---|---|
| authentication/02 D4 표에 `offers` 행(계정 상태 트리거 예외) | NSU-167(강석윤 님) | 요청 본문을 설계 확정 뒤 지휘 세션에 보낸다 |
| #428이 먼저 머지되면: `docs/runbook/account_withdrawal.md` 확인 SQL에 `('offers', (SELECT count(*) FROM offers WHERE event_partner_id = t.id OR artist_id = t.id))` 행, `AccountWithdrawalProcedureIntegrationTest`의 지운 표 목록에 `offers`, `AccountWithdrawalIntegrationTestBase.deleteWithdrawalData` 목록에서 `offers`를 `events` 앞에(FK). 남은 행은 당사자 열이 둘이라 `event_partner_id = :id OR artist_id = :id`로 센다 | 이 PR(머지 직전) | 강석윤 님 파일이라 PR 특이사항이다. 탈퇴 뒤 남은 개인정보 행을 세는 목록이라 빠지면 확인이 비게 된다 |
| 이 PR이 먼저 머지되면: 위 두 곳 | #428(강석윤 님) | 지휘 세션이 전한다 |
| SSOT: `EVT-044`의 "Offer·섭외 당사자의 열람"을 결정 11로 채우기, `DOMAIN-109` 중 이번에 쓰는 상태 셋, `AUTH-162` 5항의 파기 대상에 섭외 건(결정 16) | 지휘 세션(SSOT 0.4절 리비전 규칙) | 이 ADR 확정 뒤 |
| 용어집: 지원, 섭외 요청, 섭외 건 | 지휘 세션(Linear 용어집) | 초안: `/Users/dy/dev/NSU/nsu-command/work/design-nsu-256/glossary-draft.md` |
| 개인정보처리방침의 처리 항목(메시지·출연료)과 보관 기간 | NSU-165·NSU-133 | 지휘 세션이 전한다 |
| 화면: 지원하기, 내 섭외 건, 섭외 요청 보내기, 지원자 목록, 삭제 `409` 안내 | 이성범 님(Slack `#dev` 요청) | 초안: `/Users/dy/dev/NSU/nsu-command/work/design-nsu-256/frontend-request.md` |
| 수락·Counter Offer·행사 상태 전이. 함께 정할 것: 합의 조건을 Revision에 고정(`BOOKING-059`, D11), 성사 때 `BOOKED` 일정 처리(artist_schedule/00 Consequences의 세 안)와 일정 재확인(결정 20), 성사 뒤 당사자의 PRIVATE 상세 열람(06 Consequences) | 이슈 없음(묶음 이슈 항목 후보) | 지휘 세션이 정한다 |
| `events` 칼럼 결합(아티스트 목록 SQL) | NSU-257 | 257이 칼럼을 바꾸면 이 쿼리를 함께 고친다. 257의 `venueAddress`를 행사 요약에 넣을지는 257이 머지된 뒤 따로 정한다(지휘 세션) |
| 알림(`NOTIFY-093`의 Event 지원·Offer) | 이슈 없음 | 지휘 세션이 정한다 |

## 머지 직전 할 일

1. 마이그레이션 번호: V37은 임시다. 지휘 세션이 머지 직전에 main의 가장 큰 번호 다음으로 정한다. 12-12 기준 다른 브랜치도 V34~V40을 임시로 쓴다(V35는 #428과 NSU-220 둘).
2. `OpenApiDocsIntegrationTest`의 operation 수: 그때 main의 값에 6을 더한다.
3. 00 §10.1 태그 줄: #428(NSU-167), #420(NSU-234), NSU-145도 같은 줄에 태그를 더한다. 나중에 머지하는 PR이 모두 남긴다.
4. `RequestBudget`·`user-request-limit.properties`·user_request_limit/00 표·`UserRequestLimitPropertiesTest`: #428, #420, NSU-145도 같은 자리에 줄을 더한다. 나중에 머지하는 PR이 모두 남긴다.
5. 03: §5.6(457·458행)은 #428과, §9 오류 표와 검사 순서 표의 삭제 행은 NSU-257과 겹칠 수 있다. 나중에 머지하는 PR이 둘 다 남긴다.
6. #428이 먼저 머지됐으면 runbook 확인 SQL과 탈퇴 테스트에 `offers`를 더한다("넘기는 것").
7. PR 특이사항: 다른 사람 파일 `ErrorCode.java`·`SecurityConfig.java`(강석윤 님), 6번을 했으면 runbook·탈퇴 테스트(강석윤 님). `users` 표에 트리거를 더한다(탈퇴 흐름에 영향, H5). PR 요청 전에 바뀐 모든 파일의 작성자를 다시 확인한다.
8. `EventService.delete`: NSU-258도 고친다(도면 행 삭제). 나중에 머지하는 쪽이 `EVENT_HAS_OFFERS` 검사를 다른 삭제보다 먼저 둔다(D17).
9. #389(NSU-226)가 먼저 머지되면 22 §5의 공통 오류 줄이 00 §8의 `503 SERVER_BUSY`를 가리키는지 본다.

## 설계 과정 기록

- 2026-12-12 위험도 HIGH(새 표·마이그레이션, 동시성, 인가, 데이터 삭제 규칙). Linear priority Medium이라 architect를 돌리지 않았다.
- 지휘 세션에 올린 질문: H1~H6(14:31), H7(14:59), H8. 답: H1~H3은 사용자 결정(가·가·가), H4~H8은 지휘 세션 결정(모두 가). H7 조건은 테스트 두 개("원칙을 지키는 테스트" 1·2행)와, 06 결정 15를 고칠 때 원래 이유와 이번에 해당하지 않는 근거를 함께 적는 것이다.
- 2026-12-12 계약 번호를 19에서 22로 바꿨다(#428이 19를 쓴다, 지휘 세션).
- 근거 문서와 비교표로 설계 세션이 정한 것: 표 하나(D1), 상태 셋(D2), 경로(D3), 중복(D4·D4-1), 격리(D7), 잠금(D8), 페이지(D9), 보이는 범위(D10), 요약(D11), 출연료(D13), 한도(D14), 삭제를 막는 범위(D17), 일정을 다시 확인하지 않음(결정 20).
- 2026-12-12 문서 정합성 검사(축 3개) 지적 19건(High 0, Medium 7, Low 12)을 반영했다. 결정 11의 요약 항목을 `BOOKING-058`에 맞춰 넓힌 것, 결정 20, 표 밖 줄 수정(03 §0·§4, 04)은 지휘 세션에 알렸다.
