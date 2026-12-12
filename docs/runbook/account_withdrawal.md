# 운영자 탈퇴 처리

로그인하거나 등록한 번호를 확인할 수 없어 탈퇴 API를 쓰지 못하는 회원, 정지(`SUSPENDED`) 상태의 회원이 개인정보 창구로 탈퇴를 요청했을 때 쓴다([ADR authentication/02](../adr/authentication/02_account_withdrawal.md) D4·D9). 사용자 API([19 회원 탈퇴](../api/19_account_withdrawal.md))와 같은 DB 함수 `withdraw_account()`를 부르므로 지우는 데이터가 같다.

상태만 바꾸는 SQL(`UPDATE users SET status = 'WITHDRAWN'`)은 탈퇴 처리가 아니다. 대부분의 데이터가 남는다.

## 시작 전에

- DB에 V41 마이그레이션이 적용돼 있어야 한다(아래 확인 조회가 V37의 `event_stage_plans`, V38의 `evidence_verification_wishes`, V39의 `offers`, V41의 `performance_video_links`·`performance_video_link_takedowns`·`performance_video_link_deletions`를 읽는다). 확인: `SELECT to_regclass('performance_video_links') IS NOT NULL;`이 `t`다. 판은 배포 커밋이 아니라 DB로 고른다. 앱 버전만 되돌린 배포에서도 DB의 `withdraw_account()`는 V41 정의라 `offers`와 공연 영상 링크·두 기록을 이미 탈퇴한 계정에서도 지우고, V41 트리거는 상태 전환 때 공연 영상 링크와 두 기록을 지우며, 이 판의 확인 조회가 그것을 확인한다. DB에 V41이 없으면 이 판을 쓰지 않고, DB에 적용된 마지막 마이그레이션이 들어 있는 커밋의 이 문서 판(`git show <커밋>:docs/runbook/account_withdrawal.md`)을 따른다. 그 판이 없으면 [초기화 runbook의 순서](./demo_reset.md#창구로-받은-탈퇴-요청)를 따른다.
- 요청한 사람이 본인인지 확인한다.
- 창구 요청 기록은 [초기화 runbook "창구 요청 기록"](./demo_reset.md#창구-요청-기록)을 따른다. 이메일과 전화번호는 저장소, 이슈, Slack에 옮기지 않는다.
- 되돌릴 수 없다. 탈퇴한 계정은 다시 `ACTIVE`가 될 수 없다(DB가 거절한다).

## 대상 확인

DB 접속은 [외부 계정 삭제 runbook](./external_account_takedown.md)과 같은 방법(psql, 운영자 계정)으로 한다. 이 함수는 호출한 계정의 권한으로 도므로 모든 회원 표를 고칠 수 있는 계정이어야 한다. `\set` 줄은 psql 슬래시 명령이라 값에 작은따옴표나 역슬래시가 있으면 붙이지 않는다. 이메일은 이메일 형식, `id`와 `user_id`는 UUID 형식(8-4-4-4-12자리)인지 확인한 값만 넣는다.

```sql
\set email 'person@example.com'

SELECT id, role, status, created_at
FROM users
WHERE email = lower(btrim(:'email'));
```

결과의 `id`를 아래 두 블록에 넣는다. 결과가 없으면 그 이메일의 계정이 없거나 이미 탈퇴한 것이다. 결과의 `created_at`이 탈퇴 요청을 받은 시각보다 늦으면(요청한 회원이 그사이 직접 탈퇴하고 같은 이메일로 다시 가입한 경우) 실행하지 말고 요청자에게 다시 확인한다. 요청을 받을 때 본인 확인한 `id`를 창구 기록에 적어 두었다면 그 값만 쓴다.

## 탈퇴

`\set` 줄만 바꿔 블록 전체를 파일로 저장해 `psql -f <파일>`로 실행한다.

```sql
\set ON_ERROR_STOP on
\set user_id '00000000-0000-0000-0000-000000000000'

BEGIN;
SET TRANSACTION ISOLATION LEVEL READ COMMITTED;
SET LOCAL lock_timeout = '5s';
SELECT withdraw_account((:'user_id')::uuid);
COMMIT;
```

| 결과 | 뜻 |
| --- | --- |
| `WITHDRAWN` | 이번에 탈퇴 처리했다 |
| `ALREADY_WITHDRAWN` | 이미 탈퇴한 계정이다. 남은 데이터가 있었으면 이번에 지웠다 |
| `NOT_FOUND` | 그 ID의 계정이 없다. 아무것도 바뀌지 않았다. ID를 다시 확인한다 |

잠금을 5초 안에 얻지 못했거나(`55P03`) 교착(`40P01`)으로 끊기면 전체가 롤백되므로 같은 파일을 다시 실행한다.

## 확인

모든 줄의 `remaining`이 0이어야 한다. 0이 아닌 줄이 있으면 완료를 알리지 않고 "탈퇴" 블록을 다시 실행한 뒤 확인한다.

```sql
\set user_id '00000000-0000-0000-0000-000000000000'

WITH target AS (SELECT (:'user_id')::uuid AS id)
SELECT v.item, v.remaining
FROM target t
CROSS JOIN LATERAL (VALUES
    ('users(탈퇴 처리 안 됨)', (SELECT count(*) FROM users u WHERE u.id = t.id
        AND (u.status <> 'WITHDRAWN' OR u.email <> 'withdrawn:' || u.id OR u.phone <> 'WITHDRAWN'
             OR u.password_hash IS NOT NULL))),
    ('oauth_accounts', (SELECT count(*) FROM oauth_accounts WHERE user_id = t.id)),
    ('user_terms_agreements', (SELECT count(*) FROM user_terms_agreements WHERE user_id = t.id)),
    ('artist_profiles', (SELECT count(*) FROM artist_profiles WHERE user_id = t.id)),
    ('event_partner_profiles', (SELECT count(*) FROM event_partner_profiles WHERE user_id = t.id)),
    ('profile_images', (SELECT count(*) FROM profile_images WHERE user_id = t.id)),
    ('event_stage_plans', (SELECT count(*) FROM event_stage_plans p JOIN events e ON e.id = p.event_id
        WHERE e.event_partner_id = t.id)),
    ('artist_schedules', (SELECT count(*) FROM artist_schedules WHERE user_id = t.id)),
    ('external_accounts', (SELECT count(*) FROM external_accounts WHERE artist_id = t.id)),
    ('external_account_works', (SELECT count(*) FROM external_account_works WHERE artist_id = t.id)),
    ('external_account_audit_events', (SELECT count(*) FROM external_account_audit_events WHERE artist_id = t.id)),
    ('evidence_verifications', (SELECT count(*) FROM evidence_verifications WHERE artist_id = t.id)),
    ('evidence_verification_audit_events',
        (SELECT count(*) FROM evidence_verification_audit_events WHERE artist_id = t.id)),
    ('evidence_verification_wishes', (SELECT count(*) FROM evidence_verification_wishes WHERE artist_id = t.id)),
    ('identity_verifications', (SELECT count(*) FROM identity_verifications WHERE user_id = t.id)),
    ('identity_verification_attempts', (SELECT count(*) FROM identity_verification_attempts WHERE user_id = t.id)),
    ('ai_analysis_consents', (SELECT count(*) FROM ai_analysis_consents WHERE artist_id = t.id)),
    ('ai_recommendation_revisions', (SELECT count(*) FROM ai_recommendation_revisions WHERE artist_id = t.id)),
    ('audio_url_issuances', (SELECT count(*) FROM audio_url_issuances WHERE user_id = t.id)),
    ('saved_artists', (SELECT count(*) FROM saved_artists WHERE event_partner_id = t.id OR artist_id = t.id)),
    ('offers', (SELECT count(*) FROM offers WHERE event_partner_id = t.id OR artist_id = t.id)),
    ('performance_video_links', (SELECT count(*) FROM performance_video_links WHERE artist_id = t.id)),
    ('performance_video_link_takedowns',
        (SELECT count(*) FROM performance_video_link_takedowns WHERE artist_id = t.id)),
    ('performance_video_link_deletions',
        (SELECT count(*) FROM performance_video_link_deletions WHERE artist_id = t.id)),
    ('music(삭제 안 됨·본인확인 참조 남음)', (SELECT count(*) FROM music WHERE artist_id = t.id
        AND (deleted_at IS NULL OR registration_identity_verification_id IS NOT NULL))),
    ('events(삭제 안 됨·내용 남음)', (SELECT count(*) FROM events WHERE event_partner_id = t.id
        AND (deleted_at IS NULL OR description <> '' OR venue <> '-' OR name <> '탈퇴한 회원의 행사'
             OR num_nonnulls(venue_address, other_conditions, rehearsal, stage_size, microphones, instruments,
                             idempotency_key, request_hash) > 0))),
    ('event_comments(내용 남음)', (SELECT count(*) FROM event_comments WHERE author_id = t.id AND body IS NOT NULL)),
    ('board_posts(내용 남음)', (SELECT count(*) FROM board_posts WHERE author_id = t.id AND title IS NOT NULL))
) AS v(item, remaining)
ORDER BY v.item;
```

## 남는 것

완료를 알릴 때 아래를 그대로 완료로 말하지 않는다.

- 곡의 음원과 권리 서류 파일: DB에서는 바로 삭제한 곡이 되고, 파일은 서버의 정리 작업이 지운다([ADR music_upload/09](../adr/music_upload/09_music_delete.md)). 권리 중단 상태에서 지워진 곡의 문서는 남는다.
- 곡 행: 삭제 처리만 한다. 제목, 등록번호(공개 등록부와 이어질 수 있다), 파일 해시, 권리 서류·음원 revision 행은 남고, 권리 중단 상태에서 지운 곡의 서류 파일도 남는다. 보관 기준은 NSU-104·NSU-185가 정한다. 요청자에게 곡 정보를 모두 지웠다고 알리지 않는다.
- 프로필 사진 파일: 삭제 대기열에 들어가고 서버의 정리 작업이 지운다.
- 행사 무대 도면 파일: 행사를 지울 때 삭제 대기열에 들어가고 서버의 정리 작업이 지운다([ADR event_stage_plan/00](../adr/event_stage_plan/00_event_stage_plan_api.md) D7).
- AI 서버의 음원 임베딩: 지우는 연동이 아직 없다(NSU-242).
- 추천 결과, 삭제한 행사의 구조화 값(일시·지역·예산 등), 댓글·게시글의 빈 행, 관리자 접속기록은 남는다.
- 로그, 백업, 문자·메일·본인확인 외부 서비스의 기록은 이 SQL이 지우지 않는다.
