# AI 분석 동의 운영자 철회 (로그인할 수 없는 정지 계정)

정지된 아티스트가 AI 추천을 끄고 싶다고 처리방침 창구로 요청하면, 운영자가 본인을 확인한 뒤 아래 SQL로 동의를 철회한다. 앱의 "AI 추천 끄기"(`DELETE /api/v1/me/ai-recommendation`)와 같은 문장이다.

- 근거: [ADR ai_recommendation_optin/00](../adr/ai_recommendation_optin/00_ai_recommendation_optin_and_consent.md) 결정 11, [계약 13](../api/13_ai_recommendation_settings.md) §5
- 왜 운영자가 하나: 정지 계정은 로그인과 토큰 재발급이 막혀, 가진 토큰이 만료되면 끄기 API를 부를 수 없다.
- 결과: 열린 동의가 닫히고(`end_reason = 'WITHDRAWN'`) `revision`이 1 오른다. 그래서 철회 전에 화면이 받은 `revision`으로 보낸 켜기는 정지가 풀린 뒤에도 `409`다. 정지가 풀려도 꺼져 있고, 다시 켜려면 본인이 다시 동의한다.

## 처리 순서

1. 요청을 처리방침의 개인정보 창구로 받았는지 확인한다.
2. 요청자가 그 계정의 주인인지 확인한다. 가입 휴대전화 번호로 연락해 확인하는 등 창구의 본인 확인 절차를 따르고, 확인한 방법과 시각을 기록한다.
3. 아래 "사전 확인"으로 계정과 동의 상태를 본다.
4. "철회 SQL"을 실행한다.
5. "사후 확인"으로 결과를 보고, 요청자에게 처리 결과를 알린다.

## 입력값 확인

- 아티스트 ID는 UUID 형식(`xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`, 16진수)이어야 한다. 그 밖의 글자, 특히 작은따옴표(`'`)나 역슬래시(`\`)가 하나라도 보이면 붙이지 않는다. `\set` 줄은 psql 슬래시 명령이라 따옴표가 닫히면 뒤가 새 명령이 된다.
- `\set` 줄 끝에는 주석을 달 수 없다.
- 예시 값은 일부러 UUID 형식에 맞지 않게 두었다. 바꾸지 않고 실행하면 DB가 거절한다.

## SQL 실행 방법

[관리자 키 runbook](./admin_operator_keys.md)과 같은 방법으로 DB에 접속한다. 세 절의 SQL 블록은 절마다 따로 파일에 저장해 `psql -f <파일>`로 하나씩 실행한다. 한 파일에 합치면 "사전 확인"의 중단 조건을 읽기 전에 철회가 커밋된다. "사전 확인" 결과에 멈출 조건이 없을 때만 "철회 SQL" 파일을 실행한다. 한 줄씩 입력하다 오류가 나면 트랜잭션이 중단 상태로 남는다. 그때는 `ROLLBACK;`을 입력하고 처음부터 다시 한다.

변수 블록(사전 확인·철회·사후 확인 모두 앞에 붙인다):

```text
\set ON_ERROR_STOP on
\set artistId '''<아티스트 UUID>'''
\set endedAt 'clock_timestamp()'
```

## 사전 확인

```sql
SELECT id, role, status FROM users WHERE id = :artistId;
SELECT consent_version, consented_at, ended_at, end_reason
FROM ai_analysis_consents WHERE artist_id = :artistId ORDER BY seq DESC LIMIT 3;
```

- 행이 없거나 `role`이 `ARTIST`가 아니면 멈춘다. 아티스트 ID가 틀렸다.
- `status = 'WITHDRAWN'`이면 실행하지 않는다. 철회 SQL은 탈퇴 계정에 아무것도 쓰지 않는다. 탈퇴 계정의 동의 기록은 탈퇴 함수 `withdraw_account()`가 지운다(ADR 결정 7). 남은 행이 있으면 [운영자 탈퇴 절차](./account_withdrawal.md)를 다시 실행한다.
- `ended_at`이 빈 행이 없으면(동의 이력이 아예 없는 경우 포함) 이미 꺼져 있다. 그래도 철회 SQL을 실행해도 된다. 앱의 끄기와 같이 `revision`만 1 오른다.

## 철회 SQL

이 블록은 앱 코드의 상수 `AiConsentTable.WITHDRAWAL_SCRIPT`와 글자 하나까지 같아야 한다. 통합 테스트가 두 쪽을 비교하므로 한쪽만 고치면 테스트가 실패한다. 고칠 때는 코드 상수와 이 블록을 같은 PR에서 함께 고친다.

```sql
BEGIN;
SET TRANSACTION ISOLATION LEVEL READ COMMITTED;
SET LOCAL lock_timeout = '3s';
SELECT id FROM users WHERE id = :artistId FOR SHARE;
SELECT pg_advisory_xact_lock(hashtextextended('ai_analysis_consent:' || CAST(:artistId AS uuid), 0));
WITH account AS (
    SELECT id FROM users WHERE id = :artistId AND status <> 'WITHDRAWN'),
closed AS (
    UPDATE ai_analysis_consents
    SET ended_at = GREATEST(consented_at, :endedAt), end_reason = 'WITHDRAWN'
    WHERE artist_id IN (SELECT id FROM account) AND ended_at IS NULL)
INSERT INTO ai_recommendation_revisions (artist_id, revision)
SELECT id, 1 FROM account
ON CONFLICT (artist_id) DO UPDATE SET revision = ai_recommendation_revisions.revision + 1
RETURNING revision;
COMMIT;
```

- `BEGIN` 바로 뒤에서 이 트랜잭션의 격리 수준을 `READ COMMITTED`로 정한다. 잠금을 기다린 뒤의 문장이 새 스냅숏을 받아야, 먼저 잠금을 잡은 앱 요청이 커밋한 `revision`을 보고 1을 더한다. 접속의 기본 격리 수준(`default_transaction_isolation`)이 `REPEATABLE READ`여도 이 트랜잭션은 `READ COMMITTED`로 돌고 직렬화 오류(`40001`)로 실패하지 않는다([증빙 확인 runbook](./evidence_verification.md)과 같은 방식).
- 잠금 순서는 앱의 모든 쓰기 경로와 같다: `users` 행(`FOR SHARE`) → advisory 잠금 `ai_analysis_consent:<artistId>` → 동의 행·`revision` 행(계약 13 §5). 그래서 같은 순간의 켜기·끄기·탈퇴와 교착하지 않는다.
- 잠금을 3초 안에 얻지 못하면 `lock_timeout` 오류(`55P03`)로 끝나고 아무것도 바뀌지 않는다. 잠시 뒤 다시 실행한다.
- 닫는 시각은 잠금을 얻은 뒤의 시각(`clock_timestamp()`)과 `consented_at` 중 늦은 쪽이다(계약 13 §5). `now()`는 트랜잭션 시작 시각이라 쓰지 않는다. 서버 시계가 어긋나도 `ended_at >= consented_at` 검사에 걸리지 않는다.
- DB 트리거가 동의 행의 다른 칸을 바꾸는 UPDATE를 막는다. 이 SQL은 열린 행을 한 번 닫는 것만 한다.
- 마지막 문장은 이 트랜잭션이 쓴 `revision`을 돌려준다(`RETURNING revision`). 사전 확인과 철회는 따로 실행되므로, 그 사이의 앱 쓰기나 탈퇴를 사전 확인 값으로는 가려낼 수 없다. 그래서 철회의 결과는 이 반환값으로 판단한다.

## 사후 확인

철회 SQL의 실행 출력부터 본다.

- `ERROR`가 있으면 아무것도 바뀌지 않았다(`ON_ERROR_STOP`). 원인을 확인하고 다시 실행한다.
- `revision` 한 행과 `INSERT 0 1`, 마지막 줄 `COMMIT`이 보이면 철회가 반영됐다. 돌려받은 `revision` 값을 적어 둔다.
- `(0 rows)`와 `INSERT 0 0`이면 아무것도 쓰지 않았다(미처리). 사전 확인 뒤에 계정이 탈퇴(`WITHDRAWN`)한 경우다. 사전 확인을 다시 실행해 계정 상태를 확인하고, 탈퇴했으면 철회할 동의가 없다고 요청자에게 알린다.

그다음 지금 상태를 한 문장으로 읽는다. 두 값을 따로 조회하면 그 사이에 다른 쓰기가 끼어 섞인 값을 보게 된다.

```sql
SELECT
    (SELECT count(*) FROM ai_analysis_consents
     WHERE artist_id = :artistId AND ended_at IS NULL) AS open_consents,
    (SELECT revision FROM ai_recommendation_revisions
     WHERE artist_id = :artistId) AS revision;
```

- `revision`이 철회가 돌려준 값과 같으면 철회 뒤에 다른 쓰기가 없었다. 이때 `open_consents`는 `0`이고, 끝이다.
- `revision`이 돌려받은 값보다 크면 철회 뒤에 앱에서 다른 쓰기가 있었다. `open_consents = 1`이면 정지가 풀린 아티스트가 그 뒤에 다시 켠 것이다. 철회는 반영됐지만 지금은 켜져 있다고 요청자에게 알린다.
- 추천 판정 뷰(`ai_recommendation_enabled_artists`)는 정지 계정이면 철회 전에도 비어 있으므로 성공의 증거로 쓰지 않는다.

- 이 아티스트의 곡은 바로 새 추천·다시 보기·새 재생 주소에서 빠진다. 이미 발급한 재생 주소는 만료(최대 10분)까지 유효하다.
- 올린 원본과 분석 결과는 곡을 지우거나 탈퇴할 때까지 남고, 추천에만 쓰지 않는다(ADR 알려진 한계, NSU-206).
