# ADR: PRIVATE 행사는 등록자와, 행사 조건에 맞는 실명 본인확인 아티스트만 본다

- 상태: **Proposed** (설계 리뷰와 PR 리뷰에서 확정). 결정 1의 판정식(A)과 결정 13의 버전 비교 시점(V1)은 2026-12-02 사용자가 정했다(지휘 세션 질문)
- 결정일: **2026-12-02** (NSU-127 설계 세션). 결정 15는 2026-12-12 NSU-256 설계 세션이 고쳤다([offers/00](../offers/00_offers_and_applications.md), 지휘 세션 결정 H7)
- 관련: [03 행사 API §0·§4·§5.4·§9·§11·§12.3](../../api/03_events.md), [09 아티스트 프로필 API §3·§8](../../api/09_artist_profile.md), [02 추천 응답 §5·§7](../../api/02_recommendation_trust_and_new_artist.md), [08 실명 본인확인 API](../../api/08_identity_verification.md), [11 아티스트 일정 API](../../api/11_artist_schedules.md), [ADR 04 행사 내용 불변식과 관리 가능한 행사 읽기](./04_event_content_invariants_and_access.md), [recommendation_eligibility/00 Eligibility 판정식](../recommendation_eligibility/00_eligibility_rules.md), [identity_verification/01 본인확인 시도와 기록](../identity_verification/01_identity_verification_attempt_and_record.md), [artist_profile/00](../artist_profile/00_artist_profile_api.md), [artist_schedule/00](../artist_schedule/00_artist_schedule_api.md), [logging/00](../logging/00_structured_logs_and_request_id.md), SSOT `EVT-042`·`EVT-043`·`EVT-044`·`SEC-100`·`SEARCH-049`·`AI-MATCH-051` v1.17·`CMT-045`, NSU-127, NSU-129, NSU-191, NSU-125

---

## Decision

1. **PRIVATE 행사는 등록자와, 아래 조건을 모두 만족하는 사용자만 본다.**

   | 조건 | 통과 기준 | 근거 |
   |---|---|---|
   | 실명 본인확인 | `IdentityVerifications.isVerifiedArtist(viewerId)`가 참이다. 곧 실명 본인확인 기록이 있는 `ACTIVE` ARTIST(`VERIFIED_ARTIST`)다. EVENT_PARTNER, 정지·탈퇴 계정, 기록이 없는 ARTIST는 거짓이다 | `EVT-043`, identity_verification/01 |
   | 프로필 | 프로필이 있다. 공연 가능 지역과 출연료 최소를 입력했고 출연료 최소가 0 이상이다. 행사가 공연 형태를 정했으면 공연 형태도 입력했다 | Eligibility `PROFILE_MISSING`·`PROFILE_INCOMPLETE` |
   | 행사 시간대 일정 | `AVAILABLE` 일정이 행사 시간대 `[시작, 끝)` 전체를 덮는다. 맞닿은 일정은 이어진 것으로 본다. 겹치는 `HOLD`·`BOOKED`·`UNAVAILABLE` 일정이 없다 | Eligibility `SCHEDULE_*` |
   | 지역 | 공연 가능 지역에 행사의 시·군·구나 그 시·도가 있다 | Eligibility `REGION` |
   | 예산 | 출연료 최소 ≤ 행사 예산 최대(경계 포함) | Eligibility `BUDGET` |
   | 공연 형태 | 행사가 정했을 때만 본다. 그 형태가 프로필 공연 형태에 있다 | Eligibility `PERFORMANCE_TYPE` |
   | 장르 | 행사 장르(1~3개)와 프로필 장르(0~3개)가 하나 이상 겹친다. 프로필 장르가 비면 실패다 | `EVT-043`·`EVT-044`, artist_profile/00 |

   - 프로필부터 공연 형태까지는 추천 후보의 아티스트 조건(`AI-MATCH-051` v1.17, ADR recommendation_eligibility/00)과 같은 식이고 같은 코드로 판정한다(결정 5).
   - 판정에 필요한 데이터(프로필, 일정)가 없으면 볼 수 없다(fail-closed).
   - 저작권 조건은 곡마다 판정하는 조건이라 열람에 쓰지 않는다. 계정 활성 조건은 실명 본인확인 조건에 들어 있다.
   - 출연료는 `EVT-044` 예시의 범위 겹침이 아니라 Eligibility의 예산 식이다. 예산보다 출연료가 싼 아티스트도 본다.
   - 장르 조건을 넣은 판정식은 2026-12-02 사용자가 골랐다(아래 "비교: 판정식"의 A).

2. **볼 수 없으면 행사가 없는 것과 같다.** `404 EVENT_NOT_FOUND`이고 본문도 같다. 어느 조건에서 떨어졌는지 응답에 담지 않는다. 새 오류 코드는 없다.
   - 판정 조회(본인확인, 프로필, 일정)가 예외로 끝나도 볼 수 없는 것으로 보고 같은 `404`를 돌려준다. `EventAccess`가 포트 호출 한 곳을 감싸 예외를 잡고, 원인 예외를 ERROR 로그(`PRIVATE 행사 열람 판정에 실패해 거부했다: eventId={}, viewerId={}`)로 남긴 뒤 `EVENT_NOT_FOUND`를 던진다. 판정 조회만 실패할 때 `500`을 돌려주면, 등록자가 아닌 사용자가 "있는 PRIVATE 행사(`500`)"와 "없는 행사(`404`)"를 상태 코드로 가를 수 있기 때문이다.
   - 행사 조회 자체가 실패하면 누구에게나 `500`이다. 행사가 있는지와 관계없이 같은 결과라 존재가 드러나지 않는다. DB 연결을 연결 대기 상한 안에 빌리지 못하면 행사를 읽기 전이므로 누구에게나 `503 SERVER_BUSY`다([db_timeouts/03](../db_timeouts/03_connection_wait_response.md)).
   - 런타임 예외를 모두 잡는다. 판정의 버그(예: `NullPointerException`)도 열람 허용이 아니라 거부와 ERROR 로그로 끝난다(fail-closed). `BusinessException`은 `RuntimeException`이라 트랜잭션은 롤백된다.
   - 경계: 이 보장은 판정 조회가 예외로 끝나고 롤백이 성공하는 경우까지다. 판정 도중 DB 연결 자체가 끊겨 롤백도 실패하면 Spring이 롤백 예외를 던지고 `500`이 될 수 있다. 이 경우를 `404`로 바꾸려면 트랜잭션 바깥에 판정 실패 표시를 넘기는 장치가 더 필요하다. 요청자가 연결 끊김을 일으킬 수 없고, 같은 장애는 다른 요청의 행사 조회도 `500`으로 만들므로 받아들인다. 테스트는 판정 포트가 예외를 던지는 경우만 다룬다.

3. **판정은 요청마다 지금의 데이터로 한다.** 결과를 캐시하지 않는다. 아티스트가 프로필·일정을 바꾸거나 등록자가 행사를 바꾸면 다음 요청부터 결과가 바뀐다.
   - 상세 조회 한 번의 행사 조회와 판정 조회는 같은 DB 스냅숏을 본다. `EventService.get`을 `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)`로 한다. PostgreSQL의 REPEATABLE READ는 트랜잭션의 첫 문장에서 잡은 스냅숏을 끝까지 쓴다. 그래서 행사 조회 뒤에 커밋된 삭제·본인확인·프로필 변경이 판정에 섞이지 않는다. 기본 격리(READ COMMITTED)면 문장마다 스냅숏이 달라, 행사를 읽은 뒤 등록자가 삭제하고 아티스트가 본인확인을 마친 경우 행사가 있는 동안 한 번도 자격이 없던 아티스트가 삭제 전 본문을 `200`으로 받는다.
   - 읽기 전용 REPEATABLE READ 트랜잭션은 직렬화 실패(`40001`)가 나지 않는다. 쓰기 충돌에서만 나기 때문이다. Spring Boot의 `JpaTransactionManager`는 `HibernateJpaDialect`로 격리 수준을 JDBC 연결에 적용하고 끝나면 되돌린다.
   - 쓰기(UPDATE·CANCEL·DELETE)와 추천 생성의 격리는 바꾸지 않는다. 이 연산들은 PRIVATE 판정을 부르지 않으므로(결정 15) 행사와 판정 데이터를 섞어 읽을 일이 없다. 등록자의 쓰기는 행 잠금(결정 7)이 지킨다. 지원(`APPLY`, NSU-256)은 판정을 부르므로 지원 트랜잭션(offers 모듈)이 REPEATABLE READ다(결정 15).

4. **행사 상태는 열람에 영향이 없다.** 조건에 맞는 아티스트는 취소한 행사, 시작한 행사, 지난 행사도 본다. 03 §5.2가 모든 상태의 조회를 허용하기 때문이다. 삭제한 행사는 모두에게 `404`다.
   - 일정 조건은 그 행사 시간대의 지금 일정으로 본다. 그 시간대가 `HOLD`·`BOOKED`가 된 아티스트는 더 보지 못한다(Consequences).

5. **판정은 `recommendation.eligibility.application`의 `CanViewPrivateEvent` 구현이 한다.**
   - 구현 클래스 `MatchingArtistCanViewPrivateEvent`는 package-private `@Component`다. `DenyingCanViewPrivateEvent`는 지운다. 같은 인터페이스의 빈이 둘이면 서버가 뜨지 않는다.
   - 의존 방향은 지금처럼 `recommendation.eligibility → event` 한쪽이다. `event`는 `recommendation`을 모른다. 그래서 패키지 순환이 생기지 않는다.
   - 아티스트 조건 판정(지금 `EligibilityFilter`의 `firstFailure`와 그 helper)을 같은 패키지의 package-private 클래스 `ArtistConditions`로 옮긴다. `EligibilityFilter`와 열람 판정이 이 코드를 함께 부른다. 옮기기는 동작을 바꾸지 않는다. 기존 `EligibilityFilterTest`는 기대값을 바꾸지 않고 통과해야 한다.
   - 장르 조건은 열람 판정에만 둔다. 추천 Eligibility는 장르를 보지 않는다(`AI-MATCH-051`, `TRUST-143`).
   - 추천 지표(`eligibility.passed`·`eligibility.rejected`)와 그 `condition` 태그 값은 그대로 `EligibilityFilter`에만 있다. 열람 판정은 이 지표를 바꾸지 않는다.
   - 포트 `CanViewPrivateEvent.canView(Event, UUID)`의 모양은 그대로다. Javadoc에 계약을 적는다. 등록자가 아닌 사용자의 PRIVATE 행사에만 불린다. 조건 중 하나라도 실패하면 `false`다. 읽기만 한다. 조회가 실패하면 예외를 던진다. 호출자 `EventAccess`가 그 예외를 거부(`404`)로 바꾼다(결정 2).
   - 행사에서 판정 입력을 만드는 길은 `EligibilityInput.of(Event)` 하나다. 지금 `EventSnapshot.of` 안에 있는 변환을 옮기고 `EventSnapshot.of`도 이것을 쓴다. 열람 판정은 `EventSnapshot`을 쓰지 않는다. 지문과 음악 조건이 필요 없기 때문이다. 장르는 `Event.getGenres()`로 읽는다.
   - 판정에 쓰는 프로필 값 `ArtistProfile`에 장르(`Set<Genre> genres`)를 더한다. `SavedArtistProfileReader`가 저장된 장르를 그대로 옮긴다. 비었으면 빈 집합이다.

6. **판정은 조회가 적은 순서로 한다.** 실명 본인확인 → 프로필·일정 읽기 → 아티스트 조건 → 장르다. 본인확인에서 떨어지면 프로필·일정을 읽지 않는다.

   | 호출자 | 상세 조회 1건에 더하는 조회 |
   |---|---|
   | 등록자, PUBLIC 행사의 모든 사용자 | 0 |
   | 실명 본인확인이 없는 사용자(EVENT_PARTNER 포함)의 PRIVATE 행사 | 1 (본인확인) |
   | 실명 본인확인 아티스트의 PRIVATE 행사 | 3 (본인확인, 프로필, 일정) |

   - 세 조회는 모두 인덱스를 쓴다. 본인확인은 `identity_verifications.user_id` 유일 키와 `users` 기본 키, 프로필은 기본 키, 일정은 `ix_artist_schedules_user_start`다. 외부 호출은 없다.

7. **등록자가 아닌 사람의 수정·취소·삭제는 행을 잠그지 않는다.** ADR 04 Consequences가 이 이슈에 남긴 전제다.
   - `EventAccess.load`는 잠그는 연산(UPDATE·CANCEL·DELETE)에서 먼저 등록자 조건을 넣은 잠금 조회(`findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull`)를 한다. 행을 찾으면 호출자가 등록자이고, 지금처럼 잠근 행으로 판정한다. 등록자에게는 열람 판정을 부르지 않는다.
   - 찾지 못하면 잠그지 않는 조회(`findByIdAndDeletedAtIsNull`)로 읽어 판정한다. 없으면 `404`다. 있으면 `Operation.admit`이 PUBLIC 행사면 `403`(등록자 아님), PRIVATE 행사면 판정 없이 `404`를 던진다(결정 15). 잠그는 연산은 모두 등록자만 하는 일이라 이 길은 늘 거절로 끝난다.
   - 잠그지 않는 조회가 호출자 자신의 행사를 돌려주면(두 조회 사이에 행사가 커밋된 경우) 잠그지 않은 행으로 진행하지 않고 `404`로 거절한다. 잠금 조회 시점에는 행사가 없었기 때문이다. 이 길에서 등록자의 쓰기가 통과하는 일은 없고, 단위 테스트로 고정한다(PR #311 리뷰).
   - 그래서 잠그는 연산에서는 열람 판정 조회가 돌지 않는다. 등록자가 아닌 사람은 행 잠금을 잡지 않고, 등록자의 잠금을 기다리지도 않는다. PostgreSQL은 `WHERE`를 통과한 행만 잠그므로, 등록자 조건이 맞지 않는 잠금 조회는 행을 잠그지도 기다리지도 않는다.
   - "잠그는 연산은 등록자만 한다"(`Lock.WRITE ⇒ Who.OWNER`)를 단위 테스트로 고정한다. 이 불변식이 깨지면 잠그지 않은 행을 고치는 길이 생긴다.
   - 등록자의 조회 수는 지금과 같다(잠금 조회 1번). 등록자가 아닌 사람은 2번(등록자 조건 잠금 조회, 잠그지 않는 조회)이고 판정 조회는 없다.
   - 옛 잠금 조회 `findWithLockByIdAndDeletedAtIsNull`은 쓰는 곳이 없어지므로 지운다.

8. **거부와 허용 모두 INFO 로그 한 줄을 남긴다.** 거부는 `PRIVATE 행사 열람을 거부했다: eventId={}, viewerId={}, reason={}`이다.
   - `reason`은 처음 실패한 조건 하나다. `NOT_VERIFIED_ARTIST`, `PROFILE_MISSING`, `PROFILE_INCOMPLETE`, `SCHEDULE_INVALID`, `SCHEDULE_BLOCKED`, `SCHEDULE_NOT_COVERED`, `REGION`, `BUDGET`, `PERFORMANCE_TYPE`, `GENRE` 중 하나다. 본인확인 다음 값들은 Eligibility의 탈락 사유 이름과 같다.
   - 행사 ID와 사용자 ID는 내부 UUID라 남긴다(logging/00 결정 7). 프로필·일정 값(지역, 출연료, 장르, 시각)과 record 전체는 남기지 않는다(logging/00 결정 8의 S2b).
   - 허용은 상세 조회에서만 남긴다. `EventService.get`이 돌려줄 행사가 PRIVATE이고 호출자가 등록자가 아니면 `PRIVATE 행사 열람을 허용했다: eventId={}, viewerId={}`를 INFO로 남긴다. 요청 완료 줄(logging/00 결정 5)은 `200`을 DEBUG로만, 그것도 경로 패턴만 남겨 누가 어느 행사를 봤는지 알 수 없기 때문이다.
   - 허용 로그를 `EventAccess`나 `canView` 안에 두지 않는다. 판정은 열람 허가를 계산할 뿐이고, 상세 조회 응답을 정하는 곳은 `EventService.get`이다. 다른 경로가 `VIEW`를 쓰게 되어도 그 요청이 열람으로 남지 않는다.
   - 허용 로그의 뜻은 "상세 조회 요청에 열람을 허용했다"이다. 응답 본문이 전송됐는지는 기록하지 않는다. 그래서 `HEAD`(Spring MVC가 `@GetMapping`으로 처리), 응답 중 연결 끊김, 응답 직렬화 실패도 허용으로 남는다. 이 로그는 "누가 어느 PRIVATE 행사의 열람 허가를 받았는지"를 추적하는 기록이고, 허가를 받은 사용자는 본문을 받을 자격이 있으므로 전송 여부를 가르지 않는다.
   - 등록자 자신의 조회와 PUBLIC 조회는 남기지 않는다.
   - 새 지표는 두지 않는다.

9. **아티스트용 행사 목록 API는 이 이슈에서 만들지 않는다.** NSU-191(`SEARCH-049`)로 나눴다. 12-12 시연(NSU-129 순서 3번)은 상세 조회 `200`만 필요하다. NSU-191은 상세 조회와 같은 판정을 써야 한다(Consequences).

10. **등록 화면의 PRIVATE 안내 문구를 이 PR에서 바꾼다**(2026-12-02 지휘 세션 결정).
    - 파일은 `frontend/src/features/my-page/organizer-events.js`의 PRIVATE 설명(16행)과 주석(10행)이다. 이성범 님 파일이라 PR 특이사항으로 알린다.
    - 새 문구: "실명 본인확인을 마친 아티스트 중 일정·지역·예산·장르·공연 형태가 이 행사와 맞는 아티스트만 볼 수 있어요."
    - 지금 문구("지금은 아티스트 정보가 없어 등록한 사람만 볼 수 있어요. …")를 두면 머지 뒤 등록자가 노출 범위를 잘못 알고 PRIVATE을 고른다.
    - 이미 PRIVATE으로 등록한 등록자에게 따로 알리지 않는다. 배포 환경이 없어(`.github/workflows`는 CI와 리뷰뿐) 실제 등록자가 없다. 머지 공지(`#dev`)에 한 줄 넣는다.

11. **공유 파일은 `lombok-style-files.txt`만 바꾼다.** 문서는 03(머리말, §0·§4·§5.4·§9·§11·§12), 09(머리말, §3·§8), 02(§5·§7의 한 줄씩), ADR 04(이 ADR을 가리키는 문장 두 개)를 고친다. 모두 김동엽 님이 만든 파일이다. 새 운영 파일 두 개(`ArtistConditions`, `MatchingArtistCanViewPrivateEvent`)를 목록에 더한다. `ErrorCode`, `SecurityConfig`, `OpenApiDocsIntegrationTest`, `docs/api/00_conventions.md`는 바꾸지 않는다. 새 오류 코드, 새 경로, 응답 모양 변경이 없기 때문이다. 다른 세션의 파일(`comment/`, `docs/api/04`·`05`·`10`, music_upload ADR)도 고치지 않는다. 예외는 하나다. NSU-128(PR #301)이 먼저 머지되어 main을 병합할 때, 이 ADR이 지운 옛 잠금 조회를 쓰던 `CommentConcurrencyIntegrationTest` 한 줄을 등록자 조건 잠금 조회로 바꿨다. 테스트가 보는 동작(행사 수정이 잡은 잠금이 댓글 쓰기를 막지 않음)은 그대로다. PR #311 리뷰 수정으로 `EventComments`가 `VIEW` 대신 `COMMENT`를 쓰게 했고(결정 15), ADR event_comments/00의 결정 5와 "행사 판정 위치"를 함께 고쳤다. 두 파일 모두 김동엽 님이 만들었다.

12. **외부 공개 API 조사(public-api-scout)는 하지 않는다.** 판정에 쓰는 데이터(본인확인, 프로필, 일정)가 모두 우리 DB에 있다.

13. **행사 수정의 버전 비교는 NSU-191(행사 검색)에서 도입한다**(2026-12-02 사용자 결정, 아래 "비교: 행사 수정의 버전 비교 시점"의 V1).
    - 03 §5.4는 "아티스트의 행사 검색이나 PRIVATE 판정을 열 때 버전 비교(`version` 또는 `If-Match`, 충돌 시 `409`)를 함께 도입한다"고 적었다. 오래된 화면의 저장으로 PRIVATE이 PUBLIC으로 돌아가는 위험을 "드러나는 범위가 행사 주소를 아는 로그인 사용자로 한정되므로" 받아들인 것이다.
    - NSU-127은 행사를 찾는 길을 더하지 않아 받아들인 이유가 그대로 맞다. 범위가 넓어지는 것은 목록(NSU-191)이다. 그래서 03 §5.4의 시점을 NSU-191로 고친다.
    - NSU-127 뒤에는 행사 조건(장르·지역·예산 등)이 오래된 화면의 값으로 돌아가 PRIVATE 행사를 볼 수 있는 아티스트가 넓어질 수도 있다. 이것도 행사 주소를 아는 아티스트로 한정된다.

14. **아티스트 프로필·일정의 버전 비교는 이번에도 두지 않는다.** artist_profile/00이 "필드가 접근 제어에 쓰이면" 다시 보기로 한 시점이 이 이슈다.
    - 프로필과 일정은 아티스트 본인의 값이다. 두 화면의 경합에서 남는 값은 본인이 `PUT` 한 번으로 직접 저장할 수 있는 값과 같다(artist_profile/00 Consequences "동시 수정"). 그래서 열람 조건에 쓰여도 권한 상승이 생기지 않는다. 일정도 같다(artist_schedule/00).

15. **PRIVATE 판정은 상세 조회(`VIEW`)와 지원(`APPLY`, NSU-256)에서만 한다. 등록자가 아닌 사람의 PRIVATE 행사 수정·취소·삭제·추천 생성은 조건과 관계없이 `404`다.**
    - 메커니즘: `Operation.admit`은 연산이 `VIEW`나 `APPLY`일 때만 `CanViewPrivateEvent`를 부른다. 다른 연산에서 등록자가 아닌 사람의 PRIVATE 행사는 판정 없이 `EVENT_NOT_FOUND`다. PUBLIC 행사는 지금처럼 `403`이다.
    - 이유: 쓰기·추천 생성에서 `403`과 `404`를 판정으로 가르면, 그 트랜잭션도 행사와 판정 데이터를 한 스냅숏으로 읽어야 한다. 쓰기 트랜잭션을 REPEATABLE READ로 바꾸면 등록자끼리의 동시 수정이 직렬화 실패(`40001`)로 끝나 재시도가 필요하다. 판정을 부르지 않으면 이 경로에서 시점이 섞일 일 자체가 없다.
    - 2026-12-12 고침(NSU-256, [offers/00](../offers/00_offers_and_applications.md) 결정 6·7, D6·D7): 지원(`APPLY`)에서도 판정한다. 위 이유는 등록자의 쓰기 트랜잭션을 REPEATABLE READ로 바꾸면 등록자끼리의 동시 수정이 `40001`로 끝난다는 것이다. 지원에는 이 이유가 해당하지 않는다.
      - 지원은 행사 행을 고치거나 수정용으로 잠그지 않는다(`FOR UPDATE`·`FOR NO KEY UPDATE` 없음). INSERT의 삽입 가드가 행사 행을 `FOR SHARE`로 읽을 뿐이다. 공유 잠금이라 지원끼리는 막지 않고, 등록자의 쓰기 잠금(`FOR NO KEY UPDATE`)과는 차례로 처리된다.
      - REPEATABLE READ는 지원 트랜잭션(offers 모듈)에만 건다. 등록자의 수정·취소·삭제와 섭외 요청은 READ COMMITTED 그대로다. 그래서 등록자 쪽은 지원 때문에 `40001`로 끝나지 않고, 진행 중인 지원이 끝날 때까지 잠깐 기다릴 뿐이다.
      - 지원이 행사를 읽은 뒤 등록자가 행사를 바꾸면 지원 쪽이 `40001`(→ `503 OFFER_BUSY`)로 끝난다. 다시 보내면 바뀐 행사로 판단한다.
      - 테스트: offers/00 "원칙을 지키는 테스트" 1~3행(판정 실패 지원은 상세 조회와 같은 `404`, 등록자 수정과 지원이 겹쳐도 등록자 쪽은 `40001`로 끝나지 않음, 스냅숏 뒤 취소된 행사에 지원이 들어가지 않음).
    - 동작은 NSU-127 전과 같다. 그때도 등록자가 아닌 사람의 PRIVATE 쓰기·추천 생성은 `404`였다. 화면은 등록자에게만 수정·취소·삭제·추천 버튼을 보여 주므로 사용자 경험 차이가 없다.
    - ADR 04와 02 §5·§7의 "볼 수 있는 행사는 `403`" 규칙은 PUBLIC 행사에 대한 규칙으로 남는다. PRIVATE 행사의 존재는 상세 조회에서 조건에 맞는 사람에게만 드러난다.
    - 테스트: `EventAccessTest`에서 `VIEW`·`APPLY`가 아닌 모든 연산이 포트를 부르지 않고(`verifyNoInteractions`), 조건에 맞는 아티스트의 PRIVATE 쓰기가 `404`다.
    - 댓글(NSU-128)은 `COMMENT` 연산으로 행사를 읽는다. 잠그지 않고, 행사 상태를 보지 않고, PUBLIC 행사만 통과시킨다. PRIVATE 행사는 등록자도 판정 없이 `404`다. 처음에는 댓글이 `VIEW` 뒤에 PUBLIC을 직접 확인해서, 결과는 `404`여도 그 앞에서 본인확인·프로필·일정 조회가 돌았다. PR #311 리뷰(강석윤 님, 2026-12-03)의 지적으로 바꿨다. 그래서 판정이 도는 길은 상세 조회 하나였고, NSU-256부터 지원이 더해져 둘이다.

### NSU-127이 하는 일과 하지 않는 일

| 한다 | 하지 않는다 |
|---|---|
| PRIVATE 상세 조회의 열람 판정(결정 1~8) | 아티스트용 행사 목록(NSU-191) |
| 등록자가 아닌 사람의 쓰기 요청을 잠그지 않기(결정 7) | Offer·섭외 당사자의 PRIVATE 열람 규칙([offers/00](../offers/00_offers_and_applications.md) 결정 11: 상세 규칙은 그대로, 당사자는 섭외 건 목록에서 행사 요약을 본다) |
| 등록 화면의 PRIVATE 안내 문구(결정 10) | 아티스트 프로필 화면의 장르 안내(프로필 화면을 서버에 연결하는 프런트 작업) |
| 03 §4 계약, 09 §3 표, 02의 PRIVATE `404` 문장 | SSOT `EVT-044` 수정(지휘 세션) |
| | 행사 수정의 버전 비교(결정 13, NSU-191) |

## Context

- SSOT `EVT-043`은 PRIVATE을 "해당 Event의 조건에 맞는 Verified Artist만 열람"으로 정한다. `EVT-044`는 판정식의 예로 `artist.verified == true AND genre matches AND priceRange overlaps AND region compatible AND availability == true`를 들고, 프런트에서만 숨기지 말고 백엔드에서 검증하라고 정한다(`SEC-100`).
- 지금 `DenyingCanViewPrivateEvent`가 항상 거부해서 PRIVATE은 등록자만 본다(03 §4). 판정에 필요한 프로필(NSU-119), 일정(NSU-120), 실명 본인확인(NSU-105)이 모두 main에 있다.
- 12-12 시연(NSU-129 순서 3번)은 조건에 맞는 아티스트가 본인확인 전에는 `404`, 본인확인 뒤에는 `200`을 받는 장면이다.
- ADR 04는 이 이슈에 전제 두 개를 남겼다. 목록 조회와 행 판정을 어긋나지 않게 하는 방법(결정 6), 판정이 `FOR UPDATE` 잠금을 쥔 채 도는 문제(Consequences)다.
- 추천 Eligibility(`AI-MATCH-051` v1.17)는 아티스트 조건을 이미 판정한다. 장르는 보지 않는다. `TRUST-143`은 장르 적합성을 음악 유사도의 몫으로 둔다.
- 패키지 의존은 `recommendation.eligibility → event.recommendation`(`EligibilityInput`), `artist.profile → event.domain`이다. `event`가 Eligibility를 부르면 순환이 생긴다. 포트 `CanViewPrivateEvent`를 `event.application`에 두고 구현을 밖에 두는 구조는 ADR 04가 만들었다.
- 행사 ID는 서버가 만드는 UUIDv7이다. 앞 48비트는 시각이지만 나머지는 무작위라 주소를 추측할 수 없다.

## Rationale

### 사용하는 쪽에서 본 모양

```text
GET /api/v1/events/{eventId}   (실명 본인확인 아티스트, PRIVATE 행사)
  EventService.get                          @Transactional(readOnly = true, isolation = REPEATABLE_READ)
    EventAccess.load(eventId, viewerId, VIEW)
      events.findByIdAndDeletedAtIsNull     잠그지 않음
      Operation.admit
        등록자? PUBLIC?                       아니면
        MatchingArtistCanViewPrivateEvent.canView
          IdentityVerifications.isVerifiedArtist      조회 1
          ArtistProfileReader.findByArtistIds         조회 2
          ArtistScheduleReader.findByArtistIds        조회 3 (행사 시간대)
          ArtistConditions.firstFailure               메모리
          장르 교집합                                  메모리
        false면 404 EVENT_NOT_FOUND, true면 200

PUT /api/v1/events/{eventId}   (등록자가 아닌 사람)
  EventAccess.load(eventId, userId, UPDATE)
    findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull  → 행 없음(잠그지 않음)
    findByIdAndDeletedAtIsNull                           → 잠그지 않고 읽음
    Operation.admit → PUBLIC이면 403, PRIVATE이면 판정 없이 404 (결정 15)
```

예: 03 §4의 결혼식 PRIVATE 행사와 기준 아티스트다. 기준에서 한 가지만 바꾼다. 결과는 03 §4 표와 같고, 이 표는 거부 로그의 `reason`(결정 8)을 더한다.

| 바꾼 것 | 결과 | 거부 로그 `reason` |
|---|---|---|
| 없음 | `200` | 없음 |
| 장르 `ROCK` | `404` | `GENRE` |
| 장르 없음(`[]`) | `404` | `GENRE` |
| 출연료 200,000~400,000원 | `200` | 없음(예산보다 싸도 통과) |
| 출연료 1,000,000~2,000,000원 | `200` | 없음(출연료 최소 = 예산 최대) |
| 출연료 1,200,000~2,000,000원 | `404` | `BUDGET` |
| 일정이 10:00~12:30 `AVAILABLE` 하나 | `404` | `SCHEDULE_NOT_COVERED` |
| 일정이 10:00~12:30, 12:30~14:00 `AVAILABLE` 두 개 | `200` | 없음 |
| 일정이 10:00~12:30 `AVAILABLE`, 12:30~13:30 `BOOKED` | `404` | `SCHEDULE_BLOCKED` |
| 일정이 10:00~13:00 `AVAILABLE`, 13:00~14:00 `BOOKED` | `200` | 없음 |
| 공연 가능 지역 `26`(부산) | `404` | `REGION` |
| 공연 가능 지역 `11680`(강남구) | `200` | 없음 |
| 행사가 공연 형태 `BAND`를 정했고 프로필 공연 형태가 `[]` | `404` | `PROFILE_INCOMPLETE` |
| 실명 본인확인 기록 없음 | `404` | `NOT_VERIFIED_ARTIST` |
| 호출자가 이 행사의 등록자가 아닌 EVENT_PARTNER | `404` | `NOT_VERIFIED_ARTIST` |
| 행사를 취소함 | `200` | 없음 |

- 같은 아티스트의 일정은 상태와 관계없이 서로 겹칠 수 없다(V13 `ex_artist_schedules_no_overlap`). 그래서 막힌 일정의 예는 `AVAILABLE`을 나눠 적는다.

### 타입 스케치

```java
// event.recommendation
public record EligibilityInput(LocalDateTime start, LocalDateTime end, int performanceMinutes, String regionCode,
                               long budgetMin, long budgetMax, ArtistType artistType) {
    public static EligibilityInput of(Event event) { /* EventSnapshot.of에 있던 변환을 옮긴다 */ }
}

// recommendation.eligibility.domain
public record ArtistProfile(Set<String> performableRegionCodes, Long feeMin, Set<ArtistType> performanceTypes,
                            Set<Genre> genres) { }  // genres는 PRIVATE 열람만 쓴다

// recommendation.eligibility.application (package-private)
final class ArtistConditions {
    /** 처음 실패한 아티스트 조건. 모두 통과하면 null. EligibilityFilter.firstFailure를 그대로 옮긴다. */
    static Rejection firstFailure(EligibilityInput event, ArtistProfile profile, List<ScheduleSlot> slots) { }
}

@Component
@RequiredArgsConstructor
@Slf4j
class MatchingArtistCanViewPrivateEvent implements CanViewPrivateEvent {
    private final IdentityVerifications identityVerifications;
    private final ArtistProfileReader profiles;
    private final ArtistScheduleReader schedules;

    @Override
    public boolean canView(Event event, UUID viewerId) { }  // 결정 6의 순서, 거부면 결정 8의 로그
}

// event.repository
@Lock(LockModeType.PESSIMISTIC_WRITE)
Optional<Event> findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(UUID id, UUID eventPartnerId);

// event.application.EventAccess
public Event load(UUID eventId, UUID userId, Operation operation) {
    Optional<Event> owned = operation.locksRow()
            ? events.findWithLockByIdAndEventPartnerIdAndDeletedAtIsNull(eventId, userId)
            : Optional.empty();
    Event event = owned.or(() -> events.findByIdAndDeletedAtIsNull(eventId))
            .orElseThrow(() -> new BusinessException(ErrorCode.EVENT_NOT_FOUND));
    operation.admit(event, userId, seat, clock);
    return event;
}
```

- 일정 창구가 그 아티스트의 키를 돌려주지 않으면 `EligibilityFilter`와 같게 빈 목록으로 본다(`SCHEDULE_NOT_COVERED`).
- `Rejection` enum은 `ArtistConditions`와 `EligibilityFilter`가 함께 쓰도록 package-private으로 옮긴다. 값 이름은 지표 태그라 바꾸지 않는다.
- 이름(`MatchingArtistCanViewPrivateEvent`, `ArtistConditions`)은 `DenyingCanViewPrivateEvent`처럼 동작을 이름에 담는 지금 방식을 따른다.

### 비교: 판정식

2026-12-02 사용자가 권장안 A를 골랐다. 세 안 모두 실명 본인확인, 일정, 지역, fail-closed, 등록자 열람이 같다.

- A(권장, 채택): Eligibility 아티스트 조건 + 장르 1개 이상 겹침.
- C: Eligibility 아티스트 조건만.
- B: `EVT-044` 예시 그대로. 장르 겹침 + 출연료 범위 겹침(출연료 최소 ≤ 예산 최대, 출연료 최대 ≥ 예산 최소) + 지역 + 일정. 공연 형태를 보지 않는다.

| 관점 | A 아티스트 조건 + 장르(채택) | C 아티스트 조건만 | B `EVT-044` 예시 그대로 |
|---|---|---|---|
| 정확성 | `EVT-043`의 "조건"에 희망 장르(`EVT-042` 필수, 1~3개)까지 넣는다. 예산·형태는 승인된 `AI-MATCH-051` 식이다 | 추천 조건과 똑같다. `EVT-044` 예시의 장르 조건이 빠진다 | 예시 문구와 같다. 승인된 예산 식과 다른 예산 식이 제품에 하나 더 생기고, 등록자가 정한 공연 형태를 무시한다 |
| 보안·노출 범위 | 가장 좁다. 프로필을 넓게 적어도 고른 장르(10개 중 최대 3개)의 행사로 묶인다 | 가장 넓다. 프로필을 넓게 적은 실명 본인확인 아티스트는 주소만 알면 모든 PRIVATE 행사를 본다 | 중간. 형태를 보지 않아 넓고, 범위 겹침으로 좁다 |
| 성능 | 차이 없음(조회 최대 3번, 장르 비교는 메모리) | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성(NSU-191 목록) | 공유 조건 코드 + 장르 조건 1개 | 공유 조건 코드만 | 예산 식을 따로 만들고 목록용으로도 따로 옮긴다 |
| 운영 부담 | "왜 안 보여요"의 이유가 하나 더(장르) | 가장 적다 | 추천과 열람의 예산 기준이 달라 설명이 어렵다 |
| 사용자 경험 | 아티스트가 프로필 장르를 넣어야 PRIVATE 행사를 본다(프로필 화면 안내 필요). 추천에 나온 아티스트라도 장르가 안 겹치면 못 본다 | 장르를 넣지 않아도 된다. "추천 후보가 될 수 있는 실명 본인확인 아티스트는 본다"로 설명된다 | 출연료가 싼 아티스트가 못 보는 이유를 설명하기 어렵다 |
| 구현량 | 조금 더(`ArtistProfile`에 장르) | 가장 적다 | 가장 많다(예산 식 별도) |

권장 A의 근거는 문서로 확인한 사실이다.

1. `EVT-043`은 PRIVATE을 "해당 Event의 조건에 맞는 Verified Artist만 열람"으로 정한다. 희망 Genre는 `EVT-042`의 필수정보다.
2. `EVT-044` 예시에 genre matches가 있다. artist_profile/00은 판정식 후보로 "장르 겹침"을 적었고, 프로필 장르를 행사 장르와 같은 값 목록으로 정했다.
3. 예산·공연 형태는 최종 승인 리비전 v1.17.1에 든 `AI-MATCH-051` v1.17 식이다. recommendation_eligibility/00은 범위 겹침을 검토하고 뺐다. 예산보다 싼 아티스트가 빠지기 때문이다.
4. 장르가 빈 아티스트를 거부하는 것은 `AI-MATCH-051` v1.8의 "공연 형태를 입력하지 않은 Artist는 형태를 지정한 Event에서 통과하지 못한다"와 같은 규칙이다.
5. 프로필 값은 아티스트가 스스로 적는다. 공연 가능 지역은 0~20개이고 시·도 코드를 받아 전국을 담을 수 있다. 출연료 최소는 0을 받는다. 공연 형태는 4개를 모두 고를 수 있다(artist_profile/00 결정 2). 일정은 한 건 24시간 이하, 하루 96건까지 적는다(artist_schedule/00 결정 2·13). 그래서 C는 실명 본인확인만으로 모든 PRIVATE 행사의 조건을 맞출 수 있다.

### 비교: 판정을 둘 곳

| 관점 | M1 Eligibility 패키지에 구현하고 조건 코드를 공유(채택) | M2 `event.application`에 구현 | M3 조건 코드를 새 최상위 모듈로 옮김 | M4 열람용 판정을 따로 작성 |
|---|---|---|---|---|
| 정확성 | 추천과 열람이 같은 조건 코드를 부른다 | M1과 같다 | M1과 같다 | 두 판정이 따로 바뀌어 어긋날 수 있다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 한쪽만 고친 결함이 열람에 남을 수 있다 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | NSU-191이 같은 클래스를 쓴다 | `event ↔ recommendation.eligibility` 순환이 생긴다. 의존 검사 도구가 없어 컴파일은 되지만 경계가 무너진다 | 경계가 가장 깔끔하다 | 판정이 셋(추천·상세·목록)으로 늘 수 있다 |
| 운영 부담 | 차이 없음 | 포트를 둔 ADR 04의 구조와 반대다 | 옮기는 파일이 많아 같이 도는 세션(NSU-128·89)과 겹칠 수 있다 | 두 곳을 함께 고쳐야 한다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 중간(옮기기 + 구현 클래스 1개) | 중간 | 크다(`EligibilityInput`·조건·창구 이동) | 작다(복사) |

M1을 고른 이유: 정확성(같은 코드)과 경계(순환 없음)를 함께 지키는 안 가운데 가장 작다. M3의 깔끔한 경계는 12-12 시연 전에 파일을 크게 옮길 이유가 되지 않는다.

### 비교: 쓰기 요청의 잠금

| 관점 | L1 지금처럼 잠근 뒤 판정 | L2 등록자 조건을 넣은 잠금 조회(채택) | L3 잠금 대기 상한(`lock_timeout`) | L4 잠그지 않고 판정한 뒤 다시 잠금 조회 |
|---|---|---|---|---|
| 정확성 | 판정 결과는 같다 | 같다. `Lock.WRITE ⇒ Who.OWNER` 불변식에 기대고 테스트로 고정한다 | 같다 | 같은 트랜잭션에서 먼저 읽은 엔티티를 Hibernate가 그대로 돌려줘, 잠금 뒤 바뀐 상태를 놓칠 수 있다(`refresh` 필요) |
| 보안 | 등록자가 아닌 사람이 반복 요청으로 행 잠금을 잡아 등록자의 수정·취소를 늦출 수 있다 | 등록자가 아닌 사람은 잠금을 잡지 못한다 | 늦추는 시간이 상한으로 묶일 뿐 잡을 수는 있다 | 등록자가 아닌 사람은 잠그지 않는다 |
| 성능 | 등록자가 아닌 요청이 잠금 안에서 조회 3번을 더 한다. 등록자의 잠금 중이면 그 요청도 기다린다 | 등록자는 지금과 같은 1번. 아닌 사람은 2번이고 판정 조회 없이(결정 15) 기다리지 않는다 | 대기가 상한에서 끊긴다 | 등록자도 조회가 2번이 된다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 판정이 무거워지면 잠금 시간도 는다 | 판정이 무거워져도 잠금과 무관하다 | L1과 같다 | L2와 같다 |
| 운영 부담 | 차이 없음 | 불변식 테스트 1개 | 상한 값과 새 실패 응답을 정해야 한다 | `refresh` 누락을 리뷰로 막아야 한다 |
| 사용자 경험 | 등록자가 아닌 사람의 `403`·`404`가 늦을 수 있다 | 바로 받는다 | 상한을 넘으면 등록자도 실패 응답을 받는다 | 바로 받는다 |
| 구현량 | 없음 | Repository 메서드 1개 + `load` 몇 줄 | SQL 설정 + 실패 처리 | `refresh` 처리 |

### 비교: 행사 수정의 버전 비교 시점

2026-12-02 사용자가 권장안 V1을 골랐다(결정 13).

| 관점 | V1 NSU-191로 미룸(채택) | V2 NSU-127에 넣음 |
|---|---|---|
| 정확성 | 두 화면에서 고치면 나중 저장이 이긴다(지금과 같다) | 오래된 화면의 저장이 `409`로 막힌다. 공개 범위·조건뿐 아니라 모든 필드의 덮어쓰기가 막힌다 |
| 보안·노출 | 되돌아간 공개 범위·조건은 행사 주소를 아는 사용자에게만 드러난다. NSU-191 전까지 행사를 찾는 길이 없다 | 되돌림 자체가 막힌다. 03 §5.4의 약속을 그대로 지킨다 |
| 성능 | 차이 없음 | 차이 없음(잠근 행에서 숫자 비교 1번) |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 노출이 넓어지는 NSU-191에서 목록과 함께 넣는다 | 차이 없음 |
| 운영 부담 | 없음 | 마이그레이션 1개(`events.version`), 새 오류 code 1개(공유 파일 `ErrorCode`) |
| 사용자 경험 | 변화 없음 | 두 화면에서 고친 등록자가 "다른 화면에서 바뀌었어요, 새로고침해 주세요" 안내를 본다 |
| 구현량 | 문서 한 줄 | 백엔드(마이그레이션·DTO·오류)와 프런트(이성범 님 파일, 수정 흐름) 추가. 12-12 시연 전 일정 부담 |

V1의 근거는 확인한 사실이다. 03 §5.4가 위험을 받아들인 이유(드러나는 범위가 행사 주소를 아는 로그인 사용자)는 NSU-127 뒤에도 맞다. 03 §4의 옛 문장("아티스트 데이터와 아티스트용 행사 조회가 생기면 판정을 채운다")은 판정과 목록이 함께 열린다고 보았는데, 이번에 목록을 NSU-191로 나눴다. 내 행사 화면은 수정(PUT)을 이미 부르므로(`frontend/src/features/events/events-api.js`, NSU-125) 두 화면의 경합은 지금도 생길 수 있다.

### 비교: 아티스트용 행사 목록

| 관점 | 이 PR에 넣기 | NSU-191로 나누기(채택) |
|---|---|---|
| 정확성 | 행 판정과 목록 조건을 함께 맞춰야 한다. 맞닿은 일정을 이어 붙이는 덮기 판정은 SQL로 옮기기 어렵다 | 상세 판정 하나만 맞춘다 |
| 보안 | 목록이 생기면 프로필을 넓게 적은 아티스트의 노출 범위가 실제가 된다 | 주소를 알아야 한다(UUIDv7, 추측 불가) |
| 성능 | 후보 행사 수만큼 판정한다. 후보를 줄이는 설계가 필요하다 | 상세 1건에 조회 최대 3번 |
| 메모리 | 페이지 단위로 묶어야 한다 | 차이 없음 |
| 확장성 | 차이 없음(어느 쪽이든 같은 판정 코드를 쓴다) | 차이 없음 |
| 운영 부담 | 검색 조건·정렬·페이지 계약을 새로 정한다 | 없음 |
| 사용자 경험 | 아티스트가 행사를 찾을 수 있다 | 시연은 상세 주소로 보여 준다(NSU-129) |
| 구현량 | HIGH 설계 하나가 더 든다 | 없음 |

12-12 시연에 필요한 것은 상세 조회 `200`뿐이라는 지휘 세션 기준(2026-12-02)으로 나눴다.

### 설계 세션이 근거 문서와 권장안으로 정한 것

| 정한 것 | 근거 |
|---|---|
| 실명 본인확인은 `IdentityVerifications.isVerifiedArtist`로 본다 | identity_verification/01(다른 모듈의 입구) |
| 행사 상태와 관계없이 본다 | 03 §5.2(모든 상태의 조회 허용) |
| 볼 수 없으면 `404`, 사유를 알리지 않는다 | 03 §4·§9의 지금 규칙 |
| 판정 위치 M1, 잠금 L2, 로그·지표 | 사용자 경험 차이가 없는 기술 판단이라 권장안으로 정했다 |
| 목록 API를 나눈다 | 지휘 세션 기준(시연) |
| 등록자 알림 없음 | 실제 등록자가 없다 |

## Consequences

- 동작이 바뀐다. 조건에 맞는 `VERIFIED_ARTIST`의 PRIVATE 상세 조회가 `404`에서 `200`이 된다. 그 아티스트가 PRIVATE 행사를 수정·취소·삭제하거나 추천을 만들려 하면 지금처럼 `404`다(결정 15). 02 §5·§7에 PRIVATE 행사는 등록자가 아니면 `404`라고 적었다. 응답 모양과 오류 코드는 그대로라 breaking change가 아니다(03 §12.3).
- 등록자가 아닌 사람의 수정·취소·삭제는 행 잠금을 기다리지 않는다. 등록자끼리의 동시 요청은 지금처럼 차례로 선다. 잠금 대기 상한이 없는 것은 그대로이고, 같은 등록자의 요청만 서로 기다린다. 반복은 요청 한도(03 §5.7)가 묶는다.
- 프로필 값은 아티스트가 스스로 적는다. 프로필과 일정을 넓게 적으면 조건을 맞출 수 있다. 막는 장치는 실명 본인확인과 추측할 수 없는 행사 ID다. 누가 어느 PRIVATE 행사를 봤는지는 허용 로그(결정 8)에 남는다. NSU-191 목록이 생기면 노출 범위가 실제가 되므로, NSU-191 설계에서 이 위험을 다시 본다.
- 일정이 `HOLD`·`BOOKED`가 되면 그 아티스트는 그 행사를 더 보지 못한다. Offer나 섭외가 성사돼 일정이 바뀌면 정작 당사자가 행사를 못 보는 셈이다. Offer 설계가 당사자 열람 규칙을 정해야 한다(03 §4에 남긴다). NSU-256([offers/00](../offers/00_offers_and_applications.md) 결정 11)이 상세 열람 규칙은 그대로 두고 당사자가 섭외 건 목록에서 행사 요약을 보게 했다. 성사 뒤의 열람은 수락 설계가 다시 본다.
- 볼 수 없는 PRIVATE 행사와 없는 행사는 응답 시간이 조금 다르다(조회 1~3번 차이). 행사 ID를 모르면 이 차이를 쓸 수 없으므로 받아들인다.
- 댓글(NSU-128, PR #301로 머지)은 `EventAccess.load(COMMENT)`로 PUBLIC 행사만 받는다(`CMT-045` Public Event 댓글, 결정 15). PRIVATE 행사의 댓글 요청은 등록자를 포함해 열람 판정 조회 없이 `404`다. 조건에 맞아 PRIVATE 행사를 보는 아티스트도 댓글 API는 `404`다.
- 아티스트 프로필에 장르가 없으면 PRIVATE 행사를 볼 수 없다. 프로필 화면(체험판, 09 §8)을 서버에 연결할 때 장르 안내를 넣는다.
- NSU-129 시연 seed의 아티스트에게 프로필(행사 지역이나 그 시·도, 출연료 최소 ≤ 예산 최대, 행사가 정했으면 그 공연 형태, 행사 장르와 겹치는 장르)과 행사 시간대를 덮는 `AVAILABLE` 일정이 있어야 한다. 겹치는 막힌 일정이 없어야 한다. 지휘 세션이 NSU-129에 전한다.
- `ArtistProfile`의 생성자 인자가 늘어 호출하는 곳(운영 1곳, 테스트 3곳)이 바뀐다. 테스트의 기대값은 그대로다.
- `EventSnapshot.of`가 `EligibilityInput.of`를 쓴다. 지문·추천 입력 테스트(`FingerprintSnapshotAgreementTest`)는 그대로 통과해야 한다.
- NSU-191은 PRIVATE 행사에 이 판정을 써야 한다. 판정을 SQL로 옮기면 행 판정과 같은 결과를 내는지 같은 예시 표로 테스트한다. ADR 04 결정 6이 이 이슈에 남긴 일을 NSU-191로 넘긴다.
- SSOT `EVT-044`의 예시와 판정식이 달라진다. 판정식을 minor 변경 초안으로 적는다(지휘 세션, 03 §12.3).

### 테스트

동작마다 테스트 하나를 먼저 쓴다(`tdd`).

| 대상 | 경우 |
|---|---|
| 열람 판정(단위) | 모두 통과하면 참. 조건마다 하나만 어긋나면 거짓: 실명 본인확인 없음, 프로필 없음, 지역·출연료 미입력, 정한 형태 미입력, 시간대를 다 덮지 못한 `AVAILABLE`, 겹치는 `BOOKED`, 지역 밖, 출연료 최소 > 예산 최대, 형태 불일치, 장르 안 겹침, 프로필 장르 없음. 경계: 출연료 최소 = 예산 최대는 참, 맞닿은 `AVAILABLE` 두 개가 시간대를 덮으면 참, 끝이 맞닿기만 한 `BOOKED`는 참, 행사 지역의 시·도만 있어도 참 |
| 조회 줄이기(단위) | 실명 본인확인이 거짓이면 프로필·일정 창구를 부르지 않는다 |
| 추천과의 일치(단위) | 같은 프로필·일정 표에서 `EligibilityFilter` 통과와 열람 판정의 아티스트 조건 통과가 같다(장르·본인확인 제외) |
| 추천 지표(단위) | 열람 판정 뒤 `eligibility.passed`·`eligibility.rejected`가 그대로다 |
| 불변식(단위, `EventAccessTest`) | 행을 잠그는 연산은 모두 등록자만 하는 연산이다 |
| HTTP(통합) | 조건에 맞는 `VERIFIED_ARTIST`의 PRIVATE 조회 `200`. 같은 아티스트가 본인확인 전이면 `404`(시연 순서). EVENT_PARTNER `404`. 장르가 안 맞으면 `404`. 거부 응답 본문이 없는 행사와 같다. 조건에 맞는 아티스트와 안 맞는 아티스트의 PRIVATE PUT·취소·삭제·추천 생성이 모두 `404`이고 판정 조회가 돌지 않는다. PUBLIC PUT은 `403` |
| 잠금(통합, `EventRowLockIntegrationTest`) | 다른 트랜잭션이 행을 잠근 동안 등록자가 아닌 사람의 수정·취소·삭제가 기다리지 않고 PUBLIC이면 `403`, PRIVATE이면 `404`다. 등록자의 요청은 지금처럼 기다린다. 변이 확인: `load`를 옛 잠금 조회로 되돌리면 실패한다 |
| 잠금 놓친 등록자(단위, `EventAccessTest`) | 잠그는 연산에서 잠금 조회가 비고 잠그지 않는 조회가 호출자의 행사를 돌려주면 `404`이고 행사를 돌려주지 않는다(결정 7) |
| 빈 하나(통합) | `CanViewPrivateEvent` 빈이 하나이고 `MatchingArtistCanViewPrivateEvent`다 |
| 같은 스냅숏(통합, PostgreSQL) | 다른 조건은 맞고 본인확인만 없는 아티스트의 PRIVATE 조회에서, 행사를 읽은 뒤 본인확인 조회 전에 다른 연결로 행사 삭제와 그 아티스트의 본인확인을 차례로 커밋하면 `404`다. 끼워 넣기는 본인확인 창구를 감싼 테스트 빈에서 `REQUIRES_NEW` 트랜잭션으로 한다. 변이 확인: 격리를 빼면 `200`이 되어 실패한다 |
| 판정은 `VIEW`·`APPLY`에서만(단위 `EventAccessTest`) | `VIEW`·`APPLY`가 아닌 연산은 PRIVATE·PUBLIC 모두 포트를 부르지 않는다(`verifyNoInteractions`). 변이 확인: `VIEW`·`APPLY` 조건을 빼면 실패한다. `APPLY`는 등록자가 아닌 사람에게 판정을 부르고 실패·예외는 `404`다(NSU-256). `COMMENT`는 PRIVATE 행사를 등록자에게도 `404`로 거절하고, PUBLIC 행사는 취소·시작했어도 돌려준다 |
| 지원(통합, PostgreSQL, NSU-256) | [offers/00](../offers/00_offers_and_applications.md) "원칙을 지키는 테스트" 1~3행: 판정 실패 지원은 상세 조회와 같은 `404`, 등록자 수정과 지원이 겹쳐도 등록자 쪽은 `40001`로 끝나지 않음, 스냅숏 뒤 취소된 행사에 지원이 들어가지 않음 |
| 댓글 경계(통합) | 상세 조회가 `200`인 아티스트가 같은 PRIVATE 행사의 댓글 목록을 읽거나 댓글을 쓰면 `404 EVENT_NOT_FOUND`이고, `CanViewPrivateEvent`가 한 번도 불리지 않는다. 변이 확인: `EventComments`를 `VIEW`로 되돌리면 실패한다 |
| 판정 실패(단위 `EventAccessTest`, HTTP) | 포트가 예외를 던지면 `404 EVENT_NOT_FOUND`이고 ERROR 로그가 남는다. HTTP에서 판정 창구만 실패하게 했을 때 있는 PRIVATE 행사와 없는 행사의 상태·본문이 같다. 행사 조회가 실패하면 `500`이다 |
| 로그(단위) | 등록자가 아닌 사용자의 PRIVATE 상세 조회 허용은 INFO 한 줄(`eventId`, `viewerId`)이다. 등록자 조회, PUBLIC 조회, 댓글 요청(`COMMENT`)은 허용 로그를 남기지 않는다. 거부 로그에 `reason` 말고 프로필·일정 값이 없다 |

## Reused

- 실명 본인확인: `IdentityVerifications.isVerifiedArtist`(identity_verification/01). 새 조회 없음
- 프로필·일정: `ArtistProfileReader`·`SavedArtistProfileReader`(장르를 더함), `ArtistScheduleReader`·`SavedArtistScheduleReader`(그대로)
- 아티스트 조건: `EligibilityFilter`의 판정 코드(복사하지 않고 옮겨 함께 쓴다)
- 판정 입력: `EligibilityInput`(`of(Event)`를 더함)
- 접근: `CanViewPrivateEvent`(모양 그대로), `EventAccess`·`Operation.admit`(그대로), `EventRepository`(잠금 조회 1개를 더함)
- 오류: `BusinessException`, `ErrorCode.EVENT_NOT_FOUND`·`ACCESS_DENIED`. 새 code 없음
- 테스트: `EventAccessTest`의 표, `EventRowLockIntegrationTest`의 잠금 대기 방식, `EligibilityFilterTest`의 픽스처

## 뺀 것

| 뺀 것 | 이유 |
|---|---|
| 아티스트용 행사 목록 | 시연에 필요 없고 HIGH 설계가 하나 더 든다. NSU-191 |
| Offer·섭외 당사자의 열람 규칙 | Offer 기능이 없다. Offer 설계에서 정한다. 2026-12-12 [offers/00](../offers/00_offers_and_applications.md) 결정 11이 정했다(당사자는 자기 섭외 건 목록에서 행사 요약을 본다. 상세 열람 규칙은 그대로) |
| 판정 결과 캐시 | 조회 최대 3번이라 필요 없다. 캐시하면 프로필·일정 변경이 늦게 반영된다 |
| 새 지표 | 부르는 곳이 상세 조회 하나라 양이 적다. 거부 로그로 본다. 지표 내보내기 설정도 아직 없다(recommendation_eligibility/00) |
| 거부 사유를 응답에 담기 | PRIVATE 행사가 있다는 사실이 드러난다 |
| 등록자 개별 알림 | 실제 등록자가 없다 |
| 잠금 대기 상한 | L2로 등록자가 아닌 사람의 잠금이 사라졌다. 등록자끼리는 ADR 04 그대로다 |
| 패키지 의존 검사 도구(ArchUnit 등) | ADR 04 Reused와 같다. 의존성을 더하지 않는다 |
| 외부 공개 API 조사 | 판정 데이터가 모두 우리 DB에 있다 |

## Rejected Alternatives

- **판정식 C(장르 없음), B(`EVT-044` 예시 그대로)**: 위 "비교: 판정식". 2026-12-02 사용자가 A를 골랐다.
- **행사 수정의 버전 비교를 이번에 넣기(V2)**: 위 "비교: 행사 수정의 버전 비교 시점". 2026-12-02 사용자가 V1을 골랐다.
- **상세 조회를 기본 격리(READ COMMITTED)로 두기**: 행사와 열람 자격을 다른 시점의 값으로 판정한다(결정 3).
- **등록자가 아닌 쓰기·추천 생성에도 판정을 돌려 `403`·`404` 가르기**: 그 트랜잭션도 한 스냅숏이 필요하고, 쓰기 트랜잭션의 REPEATABLE READ는 등록자의 동시 수정을 `40001`로 실패시킨다(결정 15). 지원(NSU-256)은 행사 행을 고치지 않고 REPEATABLE READ를 지원 트랜잭션에만 걸어 이 이유에 해당하지 않으므로 판정한다(결정 15).
- **허용 로그를 응답 전송 뒤(컨트롤러, `GET`만)에 남기기**: 로그의 뜻을 열람 허가로 정해 필요 없다. 전송 성공도 연결 끊김까지 보장하지 못한다(결정 8).
- **판정 실패 표시를 트랜잭션 바깥으로 넘겨 롤백 실패도 `404`로 바꾸기**: 요청자가 일으킬 수 없는 연결 장애 경로라 장치를 더하지 않는다(결정 2 경계).
- **판정 조회 실패를 `500`으로 두기**: 판정 조회만 실패하는 동안 상태 코드로 PRIVATE 행사의 존재가 드러난다(결정 2).
- **허용 로그 없이 요청 완료 줄에 맡기기**: 요청 완료 줄은 `200`을 DEBUG로만 남기고 행사 ID와 사용자 ID가 없다(결정 8).
- **장르가 빈 프로필은 모든 장르로 보기**: fail-closed에 어긋나고, 공연 형태를 입력하지 않은 아티스트를 떨어뜨리는 `AI-MATCH-051` v1.8과 반대다.
- **`event.application`에 판정 구현(M2)**: 패키지 순환이 생긴다.
- **조건 코드를 새 최상위 모듈로 옮기기(M3)**: 시연 전에 옮길 파일이 많다.
- **열람용 판정을 따로 작성(M4)**: 추천과 열람이 어긋날 수 있다.
- **`EligibilityFilter.filter`에 가짜 후보 곡을 넣어 부르기**: 추천 지표가 열람 요청으로 오염되고, 곡 단위 저작권 조건이 끼어든다.
- **잠근 뒤 판정 유지(L1), 잠금 대기 상한(L3), 판정 뒤 다시 잠금 조회(L4)**: 위 "비교: 쓰기 요청의 잠금".
- **목록 API를 이 PR에 넣기**: 위 "비교: 아티스트용 행사 목록".
- **열람 판정에 `EventSnapshot` 쓰기**: 쓰지 않는 지문과 음악 조건을 요청마다 계산한다.

## 후속 이슈

| 일 | 어디서 | 상태 |
|---|---|---|
| 아티스트용 행사 검색 API(PRIVATE은 이 판정을 통과한 것만. 한 스냅숏, 판정 실패는 거부, 열람 기록을 상세 조회와 같게 할지 정한다) | NSU-191 | Backlog(2026-12-02 생성) |
| Offer·섭외 당사자의 PRIVATE 열람 규칙 | Offer 설계(`BOOKING-058`·`059`) | NSU-256에서 정함([offers/00](../offers/00_offers_and_applications.md) 결정 6·11. PRIVATE 행사 지원은 판정을 통과한 아티스트만, 당사자는 자기 목록에서 행사 요약을 본다) |
| 아티스트 프로필 화면의 장르 안내 | 프로필 화면을 서버에 연결하는 프런트 작업 | 09 §8에 남긴다 |
| SSOT `EVT-044` 판정식(v1.27 minor 초안) | 지휘 세션 | SSOT에 반영됨(2026-12-02, 같은 저장의 다른 변경으로 현재 리비전 v1.28). 변경 이력의 PR 칸은 이 PR 링크로 채운다 |
| 시연 seed의 프로필·일정 | NSU-129 | 지휘 세션이 전한다 |
| 행사 수정의 버전 비교(`version` 또는 `If-Match`, 충돌 시 `409`) | NSU-191 | 지휘 세션이 NSU-191 본문 "꼭 지킬 것"에 더한다(2026-12-02 V1 결정) |

## 설계 과정 기록

- 2026-12-02 위험도를 HIGH로 올렸다(서버 인가 판정, 03 §4 계약). Linear priority가 Medium이라 architect는 돌리지 않았다(지휘 세션 답).
- 사용자에게 올린 질문: 판정식(A·C·B, 2026-12-02 사용자가 A), 등록 화면 안내 문구를 이 PR에서 바꿀지(지휘 세션이 F1로 결정), 행사 수정의 버전 비교 시점(V1·V2, 2026-12-02 사용자가 V1).
- 지휘 세션에 보고하고 그대로 진행한 것: 목록 API는 NSU-191로 나눔, 등록자 개별 알림 없음.
- 2026-12-02 설계 리뷰(Codex, cycle `20261202T085614Z-8522c72c`) 지적 3건을 반영했다. 판정의 기준 시점을 한 스냅숏으로(결정 3), 판정 조회 실패를 `500`에서 같은 `404`로(결정 2), 허용 로그를 상세 조회에 더함(결정 8). 세 경우를 테스트 표에 넣었다. 사용자 경험 차이가 없는 기술 판단이라 설계 세션이 정했다.
- 2026-12-02 설계 리뷰 2회차(전체) 지적 3건은 1회차와 같은 종류(시점 섞임, 실패 응답, 로그의 뜻)라 사례 하나씩 고치지 않았다.
  - 시점 섞임: 장치를 넓혔다. PRIVATE 판정을 상세 조회 한 길로 모아(결정 15), 판정이 도는 트랜잭션은 모두 한 스냅숏이다. NSU-256부터 지원이 더해져 두 길이고, 지원도 한 스냅숏(`REPEATABLE READ`)에서 판정한다. 댓글(NSU-128)의 `VIEW`는 PRIVATE이면 판정 결과와 관계없이 `404`로 끝나 시점이 섞여도 드러나는 것이 없다.
  - 실패 응답: 경계를 적었다(결정 2). 롤백까지 실패하는 연결 장애는 보장 밖이다.
  - 로그: 뜻을 "열람 허가"로 정하고 경계를 적었다(결정 8). `HEAD`·전송 실패도 허가로 남는다.
- 2026-12-03 PR #311 리뷰(강석윤 님) P2: 댓글 요청이 `VIEW`를 써서 PRIVATE 행사의 댓글 요청에도 판정 조회가 돌았다. 결정 15의 "상세 조회에서만"과 어긋나 `Operation.COMMENT`를 더했다(결정 15). 위 2회차 기록의 댓글 `VIEW` 문장은 그 시점의 설계다. ADR event_comments/00이 처음 뺀 안이지만, 그때의 "보안·성능 차이 없음"은 `VIEW`에 판정이 붙기 전의 전제였다.
- 2026-12-12 NSU-256(design-nsu-256)이 결정 15를 고쳤다. 지원(`APPLY`)에서도 판정한다(지휘 세션 결정 H7). 원래 이유와 이번에 해당하지 않는 근거를 결정 15에 함께 적었다. 테스트 표, "뺀 것", Rejected Alternatives, 후속 이슈의 Offer 관련 행도 함께 고쳤다.
