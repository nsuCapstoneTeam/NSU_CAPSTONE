# ADR: 회원 탈퇴와 개인정보 파기

- 상태: **Proposed** (정책은 2026-11-27 Slack #dev 확정, 문서 PR 리뷰에서 확정)
- 결정일: **2026-11-27** (김동엽 동의). 2026-11-29 [Human Confirm](https://nsu-capstone.slack.com/archives/C0BUSGZSA0P/p1795935680049739?thread_ts=1795357796.734969)으로 문장을 고정했다
- 요구사항: SSOT 최종 승인 v1.17.1(현재 리비전 v1.25 초안)의 `AUTH-162` 회원 탈퇴와 개인정보 파기(v1.25 신설), `AUTH-156`·`AI-038`에 더한 v1.25 한 줄. 그 밖에 `AUTH-157`·`AUTH-160`·`AUDIT-099`
- 관련: [NSU-167 회원 탈퇴](https://linear.app/nsu-capstone/issue/NSU-167), [Slack #dev 설계 확정 스레드](https://nsu-capstone.slack.com/archives/C0BUSGZSA0P/p1795357796734969), [NSU-185 감사 기록 보관 기간](https://linear.app/nsu-capstone/issue/NSU-185), [NSU-120 공연 가능 일정](https://linear.app/nsu-capstone/issue/NSU-120), [Linear MVP 요구사항](https://linear.app/nsu-capstone/document/ssot-아티스트-행사-매칭-플랫폼-mvp-요구사항-e38bb23f87b1), [토큰 API](../../api/07_auth_tokens.md), [ADR authentication/00](./00_csrf_protection_for_bearer_api.md)

---

## Decision

D1~D9는 2026-11-27 Slack #dev에서 확정했다. D1~D4는 1차 원안을 고친 것이고, D5~D9는 1차 원안에서 의견을 구했던 항목을 확정한 것이다. 1차 원안과 달라진 점은 아래 "Slack 1차 원안에서 바뀐 것"에 모았다. 확정 뒤 NSU-120이 넘긴 공연 가능 일정 표의 처리(D4)는 D4 방식을 따르는 추가 반영이다. 이 이슈가 정할 수 없는 항목은 "남은 일"에 둔다.

### D1. 탈퇴와 재가입

탈퇴하면 계정을 `WITHDRAWN`으로 전환한다. 기존 회원 UUID는 필요한 참조를 위해 남긴다. 이메일과 휴대폰은 원래 값에서 파생하지 않은 탈퇴 전용 값으로 대체하고, `password_hash`를 비우고 로그인용 `oauth_accounts`를 삭제한다. 이메일 대체값은 현재의 정규화·유일 제약을 만족하고 정상 가입에서 사용할 수 없는 값으로 정한다.

같은 이메일·휴대폰·소셜 계정으로 일반 가입 절차를 다시 밟을 수 있다. 재가입한 회원은 새 UUID를 받으며 이전 프로필이나 연결을 승계하지 않는다. 기존 UUID에 대한 토큰도 새 계정의 자격으로 사용할 수 없다. 탈퇴 계정 복구와 `WITHDRAWN → ACTIVE` 전환은 허용하지 않는다.

### D2. 파기 시점

D4 표에서 즉시 파기 대상으로 정한 DB 데이터는 탈퇴 트랜잭션 안에서 처리한다. DB 처리에 실패하면 계정 전환과 해당 트랜잭션의 파기가 함께 롤백된다.

곡·AI Sample은 탈퇴와 함께 삭제 절차를 시작한다. `AI-038`의 권장 정책에 따라 추천 후보에서 즉시 제외하고, 원본은 7일 이내 삭제하며, 임베딩·파생 오디오 특성은 30일 이내 삭제하거나 비식별 통계 데이터로 전환한다. 이후 추천 다시 보기와 새로운 재생 주소 발급에서도 탈퇴한 아티스트의 곡을 제외한다. 이미 발급된 재생 주소는 별도로 즉시 폐기한다는 보장 없이 발급 당시의 만료 계약을 따른다. 원본·권리 서류의 정리는 NSU-103과 연계하고, 권리 검증 이력 및 동의 감사의 보존 기준은 따로 확인한다. [NSU-103](https://linear.app/nsu-capstone/issue/NSU-103)

### D3. 토큰과 동시 쓰기

탈퇴 커밋 이후 기존 Access Token으로 새로 시작한 인증 필요 API 요청은 메서드에 관계없이 `401`을 반환한다. 공개 API는 기존 인증 계약을 따른다. 기존 Refresh Token은 어느 기기에서 제출해도 현재의 DB 상태 검사로 재발급을 거절한다. 탈퇴 요청에 Refresh Token을 받지 않는다. Redis에 남은 토큰 레코드는 사용 시 소비되거나 기존 TTL로 만료된다. [토큰 API 계약](../../api/07_auth_tokens.md)

탈퇴와 동시에 실행될 수 있는 회원 데이터 쓰기는 저장 트랜잭션에서 계정 상태를 재확인하고, 탈퇴와 같은 잠금 규칙으로 직렬화한다. 쓰기가 먼저 커밋되면 탈퇴가 그 결과를 파기하고, 탈퇴가 먼저 커밋되면 쓰기가 데이터를 되살릴 수 없어야 한다. 적용 대상에는 보호 대상 데이터를 저장하는 API, 정리 작업, 운영 SQL을 포함한다. 요청 진입 시의 상태 확인은 접근 차단에 사용하고, 쓰기 경합은 저장 단계의 규칙으로 막는다.

DEMO 서버의 공개 쓰기 검사는 탈퇴 요청과 탈퇴 재인증(인증번호 발송·확인) 경로를 허용 경로에 둔다. 허용 목록 밖의 계정도 자기 정보를 지울 수 있어야 하기 때문이다. [시연 개인정보 처리 절차](../identity_verification/00_mvp_sandbox_identity_verification.md)

### D4. 파기 실행 경로

사용자 API와 운영자 처리 절차는 같은 DB 파기 규칙을 사용한다. 임의의 상태 변경 SQL은 완전한 탈퇴 처리로 취급하지 않는다. 운영자가 탈퇴를 처리할 때도 상태만 바꾸는 SQL을 쓰지 않고 같은 탈퇴 절차를 실행하도록 runbook에 적는다. 탈퇴 트랜잭션은 `READ COMMITTED`를 사용하며 아티스트 프로필(V11)·재생 기록(V25)·프로필 이미지(V29)·관심 아티스트(V31)·증빙 확인 희망 항목(V38)·섭외 건(V39)은 상태 전환 트리거가 처리한다. 그 밖의 데이터는 아래 순서 제약을 지키는 명시적 탈퇴 절차에서 처리한다. 탈퇴 절차는 먼저 `users` 상태를 `WITHDRAWN`으로 바꾸고(V11 트리거가 이때 실행된다), 그다음 다른 표를 지운다. 쓰기 경로가 `users` 행을 잠그고 `ACTIVE`를 확인하므로, 상태를 먼저 바꿔야 그사이 커밋된 쓰기를 뒤의 `DELETE`가 보고 지우고, 늦은 쓰기는 거절된다. 교착(`40P01`)으로 끊기면 탈퇴 전체가 롤백되므로 처음부터 다시 실행한다. 잠금이 겹치는 경로는 기존 모듈·운영 SQL과 순서를 맞추고, 잠금 대기에 상한을 둔다. 구체적인 잠금 획득 순서는 선행 PR 병합 후 구현 설계에서 대조한다.

| 데이터 | 처리안 |
| --- | --- |
| `users`, `oauth_accounts` | D1에 따라 회원 행의 식별 정보를 대체하고 로그인 수단을 제거한다. 이메일은 `withdrawn:<회원 UUID>`, 휴대폰은 `WITHDRAWN`이다. |
| `artist_profiles` | [PR #254](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE/pull/254)의 V11 트리거로 탈퇴 트랜잭션에서 파기한다. |
| `event_partner_profiles` | 탈퇴 트랜잭션에서 파기한다. [NSU-134](https://linear.app/nsu-capstone/issue/NSU-134) |
| `external_accounts`, `external_account_works` | 기존 외부 계정 잠금과 조율해 연결을 파기한다. 작업물은 DB의 FK cascade를 따른다. 연결·해제 감사 기록은 D6을 따른다. Redis의 표시 캐시(채널 이름·공개 영상 정보)는 탈퇴 때 지우지 않고 TTL(최대 1시간)로 만료되며, 지워진 연결을 API가 다시 보이는 경로는 없다. [외부 계정 ADR](../external_links/00_external_account_links.md) |
| `identity_verifications`, `identity_verification_attempts` | 기록을 먼저, 그 기록이 참조한 시도 행을 다음에 파기한다. NSU-89의 등록정보 일치 FK가 도입된 경우 그 참조 처리도 선행한다. [PR #245](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE/pull/245) · [NSU-89](https://linear.app/nsu-capstone/issue/NSU-89) |
| `evidence_verifications`, `evidence_verification_audit_events` | D5에 따라 탈퇴 트랜잭션에서 파기한다. [PR #256](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE/pull/256) |
| `external_account_audit_events` | D6에 따라 탈퇴 트랜잭션에서 파기한다. |
| `user_terms_agreements` | D7에 따라 탈퇴 트랜잭션에서 파기한다. |
| `artist_schedules` | 상태 UPDATE 다음에 `DELETE FROM artist_schedules WHERE user_id = :id`로 파기한다. 아티스트별 일정 잠금은 잡지 않는다. 표와 삽입 가드 트리거는 NSU-120([PR #282](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE/pull/282))이 만든다. |
| `events` | D8에 따라 소프트 삭제하고 자유 입력 칸(장소 주소 `venue_address` 포함)을 비운다. |
| 곡·AI Sample | D2를 따른다. 삭제 사유 `ACCOUNT_WITHDRAWN`으로 소프트 삭제하고, 본인확인 참조(`registration_identity_verification_id`)를 비운다. 파일은 삭제한 곡의 정리 작업이 지운다([ADR music_upload/09](../music_upload/09_music_delete.md)). 곡 행(`title`, 등록번호·등록부·대조 시각, 파일 해시)과 권리 서류·음원 revision 행은 남고, 권리 중단 상태에서 지운 곡의 서류 파일도 남는다. 보관 기준은 NSU-104·NSU-185가 정한다. |
| `saved_artists` | V31 트리거가 상태 전환 때 저장한 쪽과 저장된 쪽의 행을 지운다. |
| `offers` | V39 트리거가 상태 전환 때 그 회원이 보낸 섭외 건과 받은 섭외 건을 `id` 순서로 잠근 뒤 지운다. 명시적 절차를 고른 이유(advisory lock, 삭제 순서, 보존 조건)가 이 표에는 없어 상태 트리거로 처리한다([ADR offers/00](../offers/00_offers_and_applications.md) 결정 16). |
| `performance_video_links`, `performance_video_link_takedowns`, `performance_video_link_deletions` | #420(V41)의 탈퇴 트리거가 상태 전환 때 그 아티스트의 링크, 그 아티스트를 대상으로 한 신고 처리 기록, 그 아티스트의 지운 링크 기록을 지운다(링크 → 신고 처리 기록 → 지운 링크 기록 순). 대상이 빈 신고 처리 기록은 회원을 가리키지 않아 남는다. 트리거 없이 상태만 `WITHDRAWN`이 된 계정은 V41이 다시 정의한 `withdraw_account()`의 이미 탈퇴 분기가 같은 순서로 지운다([ADR external_links/01](../external_links/01_performance_video_links.md) 7번·15번). |
| `profile_images` | V29 트리거가 상태 전환 때 행을 지우고 파일 키를 삭제 대기열에 넣는다([ADR profile_image/00](../profile_image/00_profile_image_api.md) D9). |
| `event_stage_plans`, `event_stage_plan_deletions` | 행사를 소프트 삭제할 때(`events.deleted_at`, 탈퇴 포함) V37 트리거가 같은 트랜잭션에서 도면 행을 지우고 파일 키를 `event_stage_plan_deletions`에 넣는다. 파일은 정리 작업이 지운다. 행사 소프트 삭제는 `READ COMMITTED`여야 한다([ADR event_stage_plan/00](../event_stage_plan/00_event_stage_plan_api.md) D7). |
| `evidence_verification_wishes` | V38 트리거가 상태 전환 때 그 아티스트의 행을 지운다. 트리거 없이 상태만 `WITHDRAWN`이 된 계정은 `withdraw_account()`의 이미 탈퇴 분기가 지운다([ADR artist_trust_architecture/11](../artist_trust_architecture/11_evidence_verification_wishes.md) 9번). |
| `audio_url_issuances` | V25 트리거가 상태 전환 때 그 회원이 받은 재생 기록을 지운다([ADR recommendation_generation/03](../recommendation_generation/03_event_recommendation_playback.md) D9). |
| `ai_analysis_consents`, `ai_recommendation_revisions` | 아티스트별 동의 잠금을 잡고 지운다([ADR ai_recommendation_optin/00](../ai_recommendation_optin/00_ai_recommendation_optin_and_consent.md) 결정 7). |
| `event_comments` | 그 회원이 쓴 댓글을 삭제 처리하고 본문을 비운다. 행과 답글의 위치는 남는다. |
| `board_posts` | 그 회원이 쓴 글을 삭제 처리하고 제목·본문·내용 해시를 비운다. |
| `recommendation_results`, `recommendation_result_items`, `admin_operators`, `admin_api_keys`, `admin_access_records` | 남긴다. |

### D5. 증빙 확인 기록

NSU-33(PR #256)이 이 이슈에 맡긴 결정이다. `evidence_verifications`와 `evidence_verification_audit_events`는 복구할 수 없는 `WITHDRAWN`에서만 탈퇴 트랜잭션 안에서 파기한다. 지우기 전에 같은 트랜잭션에서 기존 runbook과 같은 아티스트·항목별 advisory lock(`evidence_verification:<artist_id>:<verification_type>`)을 잡아 기록·취소와 직렬화한다. 감사 사건 수가 동시성 기준으로 쓰이므로 `SUSPENDED`에는 이 절차를 적용하지 않는다. 탈퇴 계정을 되살리는 경로가 생기면 그 전에 기준값을 지워지지 않는 버전 열로 바꾼다.

### D6. 외부 계정 감사 기록

`external_account_audit_events`의 탈퇴 계정 행은 탈퇴 트랜잭션에서 파기한다. 이 기록의 목적은 계정이 있는 동안 "누가 왜 연결을 끊었나"에 답하는 것이다(외부 계정 ADR 7번). D1로 연락처를 파기하면 재가입한 사람과 이어 볼 수 없어 남길 이유가 약하다. 탈퇴하지 않은 계정의 감사 기록 보관 기간은 기존 ADR대로 후속으로 둔다.

### D7. 가입 약관 동의 기록

`user_terms_agreements`의 탈퇴 계정 행은 탈퇴 트랜잭션에서 파기한다. 동의 기록은 계정을 쓰는 동안 처리 근거를 보이기 위한 것이라 탈퇴하면 목적이 끝난다(개인정보 보호법 제21조). 표에는 회원 ID, 약관 ID·버전, 동의 시각만 있다. 지금 문서에서 보관을 요구하는 법령은 찾지 못했다. 확인되면 그 항목만 다른 개인정보와 분리해 보관하도록 이 결정을 고친다. 결제·계약 기능이 생기면 다시 검토한다. 곡의 권리·이용 동의 기록은 이 결정에 포함하지 않는다. [개인정보 보호법 제21조](https://www.law.go.kr/lsLinkProc.do?joNo=002100&lsClsCd=L&lsNm=%EA%B0%9C%EC%9D%B8%EC%A0%95%EB%B3%B4%EB%B3%B4%ED%98%B8%EB%B2%95&mode=11)

### D8. EVENT_PARTNER 탈퇴 시 행사

탈퇴 시점의 처리만 정한다. 삭제한 행사의 일반 보관 기간과 완전 삭제는 NSU-97이 정한다. [NSU-97](https://linear.app/nsu-capstone/issue/NSU-97) · [행사 삭제 ADR](../event_management/02_event_soft_delete.md)

- 탈퇴한 EVENT_PARTNER의 활성 행사는 소프트 삭제하고, 이미 삭제된 행사는 삭제 상태를 유지한다.
- 개인정보가 들어갈 수 있는 자유 입력 칸 `description`, `other_conditions`, `rehearsal`, `stage_size`, `microphones`, `instruments`, `venue_address`(장소 주소, NSU-257 [ADR event_management/09](../event_management/09_event_venue_address.md) 결정 7)를 비운다. NOT NULL인 `name`·`venue`는 고정 대체값으로 바꾼다.
- 구조화 값(행사 종류, 일시, 지역, 장르, 예산, 인원 등)과 `created_at`·`deleted_at`은 남긴다. 추천 생성 횟수는 추천 결과의 요청자와 생성 시각으로 세므로 그대로 유지된다.
- 추천 결과 표는 아직 `main`에 없다. 그 표가 행사 값을 복제하면 같은 칸을 비우는 처리를 그 표를 만드는 이슈에서 더한다.
- 새 UUID로 재가입한 사용자의 횟수까지 연결하는 정책은 범위 밖이다.

### D9. 재인증과 API

Bearer 인증을 통과한 현재 회원을 탈퇴 대상으로 삼는다. 일반 가입 회원은 현재 비밀번호로, 소셜 가입 회원은 계정에 등록된 휴대폰으로 받은 인증번호로 재인증한다. 인증번호는 해당 계정과 탈퇴 용도에 묶고 한 번만 사용한다. 로그인이나 등록한 번호 확인이 어려운 회원은 개인정보 삭제 요청 창구로 연결한다. [시연 개인정보 처리 절차](../identity_verification/00_mvp_sandbox_identity_verification.md)

발송·확인 제한은 가입 인증의 기본값을 그대로 쓴다. 코드 TTL 5분, challenge별 확인 5회, (받는 곳, IP)별 하루 오답 10회, 재전송 쿨다운 60초다. 서버 전체 SMS 한도와 80% 알림도 가입과 함께 센다. 탈퇴는 계정당 한 번이므로 추가 문자 비용이 작다. [가입 인증 발송 한도](../../api/signup-terms-and-send-limits.md)

`POST /api/v1/me/withdrawal`에 재인증 값을 JSON으로 보내고, 탈퇴 트랜잭션이 커밋되면 `204 No Content`를 응답한다. 비밀번호·인증번호를 URL이나 로그에 남기지 않는다. 실패하거나 검증할 수 없으면 탈퇴 상태와 DB 파기 대상은 바뀌지 않는다.

### Slack 1차 원안에서 바뀐 것

| 항목 | 1차 원안 | 확정 |
| --- | --- | --- |
| D2 | 탈퇴 트랜잭션에서 모두 즉시 파기 | DB 데이터는 즉시 파기. 곡·AI Sample은 `AI-038` 권장 기한(7일·30일) |
| D3 | 비-GET 요청만 상태 확인 | 인증이 필요한 모든 메서드에서 확인 |
| D3 Refresh Token | 탈퇴 요청에 온 토큰은 폐기 | 받지 않음. DB 상태 검사로 모든 기기의 재발급 거절 |
| D3 DEMO 쓰기 검사 | 언급 없음 | 탈퇴와 탈퇴 재인증 경로를 허용 경로에 둠 |
| D4 | 표마다 DB 트리거 | V11만 트리거, 나머지는 명시적 탈퇴 절차 |
| D5 증빙 표 | `WITHDRAWN`에서 advisory lock 후 삭제 | 같음. `SUSPENDED` 제외와 복구 경로가 생길 때의 조건을 명시 |
| D6·D7 (원안 Q3·Q2) | 탈퇴 시 삭제 제안 | 같음. D7에 보관 의무 법령이 확인되면 분리 보관하는 단서 추가 |
| D8 (원안 Q1) | 소프트 삭제, 자유 입력 칸 비움 | 같음. 비울 칸과 남길 칸을 열 이름으로 지정. 일반 보관 기간은 NSU-97 |
| D9 (원안 Q4) 재인증 | 비밀번호 / 휴대폰 인증번호. 발송 비용은 의견 요청 | 같음. 가입 인증 한도를 그대로 사용 |
| D9 API | `DELETE /api/v1/me` | `POST /api/v1/me/withdrawal` |

### 구현에서 정한 것 (2026-12-12, NSU-167)

- 파기 절차는 DB 함수 `withdraw_account(uuid)`(V36) 하나다. 사용자 API와 [운영자 runbook](../../runbook/account_withdrawal.md)이 같은 함수를 부른다. `READ COMMITTED`가 아니면 예외를 던진다.
- 잠금 순서는 `users` 행 → 각 표다. advisory lock이 필요한 표(외부 계정, 증빙, 곡, AI 동의)는 기존 쓰기 경로와 같은 키를 쓴다. 외부 계정 저장과 운영자의 증빙·외부 계정 SQL은 advisory lock보다 `users` 행 잠금을 먼저 잡도록 바꿨다.
- 댓글과 게시글은 내용을 비운다. API 탈퇴는 `ACTIVE`만 받고, 정지된 회원은 창구에서 운영자가 처리한다(2026-12-12 사용자 결정). 비운 글은 분쟁의 증거로도 남지 않는다. 숨긴 채 일정 기간 보관하는 방식은 실사용 공개 전에 검토한다.
- 탈퇴한 계정은 다른 상태로 되돌릴 수 없다(DB 트리거).

## Context

현재 재발급 서비스는 DB에서 `ACTIVE`를 확인한다. 보호 API의 Access Token은 JWT와 권한을 확인하므로 별도 계정 상태 확인이 필요하다. HTTP 메서드로만 검사 대상을 정하면 재생 기록을 남기는 곡 재생 주소 `GET`도 빠진다. V11은 아티스트 프로필 저장과 탈퇴가 겹칠 때 새 프로필이 남지 않도록 `READ COMMITTED`를 요구한다. V12의 증빙 기록 SQL은 감사 사건 수를 사용하므로, 기록 삭제와 쓰기를 같은 잠금으로 조율해야 한다. [추천·재생 API 계약](../../api/02_recommendation_trust_and_new_artist.md)

## 남은 일

이 이슈가 정할 수 없는 항목이다. 처리 방법은 2026-11-27 함께 합의했다.

- **Q1 감사 기록의 일반 보관 기간** — 탈퇴하지 않은 계정의 감사 기록(`external_account_audit_events`, `evidence_verification_audit_events`)의 보관 기간은 후속 이슈 [NSU-185](https://linear.app/nsu-capstone/issue/NSU-185)에서 정한다.
- **Q2 법령상 보존 의무** — D5~D7은 보관을 요구하는 법령을 찾지 못했다는 전제다. 법률 검토(시연 공개 전 검토 포함)에서 보존 의무가 확인되면 그 항목만 분리 보관으로 바꾼다.
- **Q3 삭제한 행사의 보관 기간** — 탈퇴와 관계없는 일반 삭제 행사의 보관 기간과 완전 삭제는 NSU-97이 정한다. 담당이 정해질 때까지 탈퇴 시 처리는 D8대로 둔다.

## Rationale

### 상태 확인을 모든 메서드에 둔다 (D3)

메서드 기준으로 나누면 부작용이 있는 `GET`이 빠진다. 지금도 곡 재생 주소 발급 `GET`은 재생 기록을 쓴다(02 §2.5, `identity_verification/00`의 공개 쓰기 예외). 확인할 `GET`을 목록으로 관리하면 새 기능이 생길 때마다 목록을 고쳐야 하고, 하나를 빠뜨리면 탈퇴 계정 아래 기록이 생긴다. `identity_verification/00`이 공개 쓰기를 기능 목록이 아닌 기본 거절로 막은 것과 같은 이유다. 대가는 인증이 필요한 요청마다 `users` 기본키 조회 1회다. 배포 전에 영향을 검증한다(Consequences).

### Refresh Token을 받지 않는다 (D3)

재발급은 이미 DB에서 `ACTIVE`를 확인한다. 탈퇴가 커밋되면 어느 기기의 토큰이든 재발급이 거절되므로, 탈퇴 요청에서 토큰 하나를 따로 폐기해도 보안상 달라지는 것이 없다. 요청 본문에는 재인증 값만 둔다.

### 명시적 탈퇴 절차로 파기한다 (D4)

V11 트리거 밖의 데이터는 단순한 행 삭제가 아니다. 증빙 표는 runbook과 같은 advisory lock을 먼저 잡아야 하고, `WITHDRAWN`일 때만 지운다는 조건이 있다(D5). 보존 의무가 확인되면(Q2) 표마다 처리가 달라질 수도 있다. 본인확인 표는 기록 → 시도 순서와 NSU-89 FK를 지켜야 한다. 외부 계정은 기존 잠금과 순서를 맞춰야 한다. 이 순서와 조건을 표마다 트리거에 나누어 넣으면 잠금 순서가 트리거 실행 순서에 묶여 앱 코드·운영 SQL과 대조하기 어렵다. 그래서 순서를 한 절차에 모으고, 운영자도 runbook으로 같은 절차를 실행하게 한다. 상태만 바꾸는 SQL은 V11 트리거 밖의 데이터를 남기므로 완전한 탈퇴로 취급하지 않는다.

## Consequences

- 보호 요청에 계정 상태 조회가 추가된다. 배포 전 인증 경로와 사용자별 쓰기 경로의 영향을 검증한다.
- 운영자의 탈퇴 처리는 runbook의 탈퇴 절차로만 한다. 상태만 바꾸는 SQL을 실행하면 아티스트 프로필 외의 데이터가 남는다.
- DEMO 서버의 공개 쓰기 허용 경로에 탈퇴와 탈퇴 재인증 경로를 추가한다.
- 연동은 PR [#245](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE/pull/245)·[#254](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE/pull/254)·[#256](https://github.com/nsuCapstoneTeam/NSU_CAPSTONE/pull/256) 병합 뒤 최신 `main`에서 구현한다. #254·#256은 2026-11-28 병합했다. PR #282(NSU-120)가 먼저 병합되면 `artist_schedules`를 함께 처리하고, 늦으면 NSU-120 쪽이 탈퇴 절차에 같은 `DELETE`를 더한다.
- 감사 기록의 일반 보관 기간(Q1)은 [NSU-185](https://linear.app/nsu-capstone/issue/NSU-185)가 맡는다.
- 동기화: Linear Requirements(v1.25 초안 `AUTH-162`), NSU-167의 수용 기준과 작업 범위, 토큰 API 계약(07 §6)은 이 결정과 함께 반영했다. API 규약(`00_conventions.md` 시연 서버 쓰기 예외에 탈퇴 재인증 포함)은 허용 경로를 실제로 추가하는 NSU-167 구현 PR에서 반영한다. [NSU-133](https://linear.app/nsu-capstone/issue/NSU-133)·[NSU-165](https://linear.app/nsu-capstone/issue/NSU-165)의 처리방침 보유기간·파기 항목(D2·D5~D8)과 NSU-97의 탈퇴 처리(D8)는 각 이슈에 넘겼다.

## Rejected Alternatives

| 안 | 버린 이유 |
| --- | --- |
| 비-GET 요청만 상태 확인 (Slack 원안) | 재생 주소 발급처럼 기록을 쓰는 `GET`이 빠진다 |
| 비-GET과 지정한 `GET`만 확인 | 목록을 빠뜨리면 탈퇴 계정 아래 기록이 생긴다. 기본 거절 원칙과 맞지 않는다 |
| 표마다 상태 트리거 (Slack 원안) | 운영자 SQL도 덮는 장점이 있다. 그러나 advisory lock, 삭제 순서, 보존 조건을 트리거마다 나누어 넣어야 하고 잠금 순서를 대조하기 어렵다 |
| `DELETE /api/v1/me` + 본문 (Slack 원안) | `DELETE` 본문은 HTTP에서 일반 의미가 정의되어 있지 않아 중간 구성요소가 거절할 수 있다. [RFC 9110 §9.3.5](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.3.5) |

## Verification

| 시나리오 | 기대 결과 |
| --- | --- |
| 일반·소셜 계정이 각각 재인증을 마쳐 탈퇴 | 커밋 뒤 `204`. 로그인은 거절되고 즉시 파기 대상 데이터는 남지 않는다. 중간 DB 작업이 실패하면 일부만 파기된 상태가 남지 않는다. |
| 다른 기기의 기존 Access·Refresh Token 사용 | 보호 조회·쓰기, 곡 재생 주소 발급 `GET`, 재발급이 모두 거절된다. |
| 같은 이메일·휴대폰·소셜 계정으로 다시 가입 | 새 UUID를 얻고 이전 프로필·연결을 승계하지 않는다. |
| 프로필 저장, 외부 계정 변경, 본인확인 완료, 증빙 기록이 탈퇴와 겹침 | 두 커밋 순서를 각각 검증한다. 파기 대상이 탈퇴 커밋 뒤 다시 생기지 않고, 잠금 대기가 무한히 이어지지 않는다. |
| ARTIST 탈퇴와 공연 가능 일정 저장이 겹침 | 두 커밋 순서 모두에서 그 회원의 `artist_schedules` 행이 남지 않는다. runbook 절차로 처리해도 같다. |
| 탈퇴 트랜잭션이 교착(`40P01`)으로 끊김 | 전체가 롤백되고, 처음부터 다시 실행해 탈퇴가 완료된다. |
| `REPEATABLE READ` 이상에서 탈퇴 실행 | V11 트리거가 예외를 내고 탈퇴 전체가 롤백된다. |
| `SUSPENDED`로 전환 | 증빙 기록·감사 행이 삭제되지 않는다. |
| 운영자가 runbook 절차로 탈퇴 처리 | 사용자 API로 탈퇴한 경우와 같은 데이터가 파기된다. |
| DEMO 서버에서 허용 목록 밖 계정이 탈퇴 | 탈퇴와 재인증 요청이 `403 DEMO_WRITE_NOT_ALLOWED`로 막히지 않는다. |
| 만료·재사용 인증번호, 다른 계정·다른 용도의 인증번호, 틀린 비밀번호 | 탈퇴가 거절되고 계정 상태 및 DB 데이터가 유지된다. |
| 탈퇴 인증번호 발송·확인 한도 초과 | 가입 인증과 같은 `429`와 `Retry-After`를 받고, 서버 전체 SMS 한도에 탈퇴 발송이 함께 들어간다. |
| ARTIST 탈퇴 후 증빙·외부 계정 감사·약관 동의 기록 | 그 회원의 `evidence_verifications`·`evidence_verification_audit_events`·`external_account_audit_events`·`user_terms_agreements` 행이 남지 않는다. 다른 회원의 행은 그대로다. |
| EVENT_PARTNER 탈퇴 | 기존 활성·삭제 행사를 조회할 수 없고, D8의 자유 입력 칸은 비고 `name`·`venue`는 대체값이 되며, 추천 생성 횟수 집계가 유지된다. |
| ARTIST 탈퇴 후 곡·AI Sample 정리 | 후보 제외와 새 재생 주소 차단은 즉시 적용되고, 원본·파생 데이터는 정한 기한에 처리된다. |
