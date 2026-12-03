# 관리자 키와 접속기록 (운영자 등록·키 발급·교체·폐기·접속기록 점검)

관리자 API([12 관리자 아티스트 조회](../api/12_admin_artist_view.md))를 부르려면 운영자로 등록하고 자기 키를 받아야 한다. 앱에는 운영자 등록과 키 발급 API가 없다. 이 절차로 한다(ADR [admin_system/00](../adr/admin_system/00_admin_authentication_and_artist_view.md) 5·8번).

- 키를 받을 운영자가 **자기 노트북에서 키를 만든다.** DB에는 키의 SHA-256 해시만 넣는다. SQL을 실행하는 사람은 다른 사람의 키를 보지 않는다.
- 키는 운영자마다 따로 쓴다. 다른 사람과 나누지 않는다(고시 제5조 ④).
- 키는 노트북 키체인(또는 비밀번호 관리자)에만 둔다. 메신저, 메일, 이슈, 커밋, 서버 셸에 적지 않는다.
- 키 수명은 기본 30일이다. 최대 90일이고, 더 길면 DB가 거절한다.
- 운영자·키·접속기록 행은 지우지 않는다. 폐기와 비활성화는 시각을 채우는 UPDATE다. 이 기록이 권한 부여·말소 내역(제5조 ③)과 접속기록(제8조)이다. 접속기록을 고치거나 지우는 SQL은 이 문서에 없고, 쓰지 않는다.
- 키가 샜다고 의심되면 바로 "키 폐기"를 한다.

## 처리 순서

### 운영자 등록 (한 번)

1. 등록할 GitHub 아이디를 정한다.
2. "입력값 확인"을 한다.
3. "운영자 등록 SQL"을 실행한다.

### 키 발급 (교체도 같다)

1. 운영자가 노트북에서 "키 만들기"를 한다. 키는 셸 변수에만 있고, 해시(64자)만 밖으로 나간다.
2. 해시와 아이디를 SQL 실행자에게 준다. 해시만으로는 인증할 수 없다.
3. "입력값 확인"을 한다.
4. "키 발급 SQL"을 실행하고, 돌려받은 키 ID를 작업 메모에 적는다.
5. 운영자가 돌려받은 키 ID로 "키체인에 저장"을 한다. 저장한 값을 다시 읽어 맞을 때만 셸 변수를 지운다.
6. 운영자가 새 키의 키체인 항목으로 "터널로 확인"을 한다. 성공 판정이 나오지 않으면 여기서 멈춘다. 교체라도 이전 키를 폐기하지 않는다.
7. 교체라면 이전 키를 "키 폐기"로 폐기한다. 이전 키의 항목으로 "터널로 확인"을 해서 401을 보고, 이전 키의 키체인 항목을 지운다(`security delete-generic-password -s nsu-admin-key -a <아이디>/<이전 키 ID>`).

### 키 폐기

1. 폐기할 키 ID를 "키 조회"로 찾는다.
2. "입력값 확인"을 한다.
3. "키 폐기 SQL"을 실행한다.
4. 운영자가 "터널로 확인"을 해서 401이 나오는지 본다.

키가 샜다면 "키가 샜을 때"도 한다.

### 운영자 비활성화 (팀을 떠날 때)

1. "입력값 확인"을 한다.
2. "운영자 비활성화 SQL"을 실행한다. 그 운영자의 모든 키가 함께 폐기된다.

비활성화는 되돌리지 않는다. `disabled_at`을 비우면 말소 내역이 사라진다(제5조 ③). 복귀 절차는 없다. 같은 사람이 다시 운영자가 되어야 하면 이 runbook과 ADR을 고치는 이슈를 만든다.

## 입력값 확인

값은 SQL 문장에 붙여 넣지 않고 `\set` 변수로 넘긴다. 값을 `\set` 줄에 붙이기 전에 다음을 눈으로 확인한다. 이 확인은 건너뛰지 않는다.

| 값 | 형식 |
|---|---|
| `login` | GitHub 아이디(영문자·숫자·`-`, 39자 이하). 등록한 대소문자 그대로 쓴다 |
| `digest` | 16진수 64자(`0-9`, `a-f`) |
| `key_id` | UUID(`8-4-4-4-12`자리, 영문자·숫자·`-`만) |
| `days` | 1~90 숫자 |
| `from`, `to` | 날짜 `YYYY-MM-DD` |
| `overlap_from`, `overlap_to` | 시각 `YYYY-MM-DD HH:MM:SS`(Asia/Seoul). SSH 기록의 초를 그대로 넣는다. SQL이 `overlap_to`의 그 초 끝까지 포함한다 |

- `\set` 줄은 psql 슬래시 명령이라 값에 작은따옴표(`'`)나 역슬래시(`\`)가 있으면 따옴표가 닫히고 뒤의 `\`가 새 명령(셸 실행 `\!` 포함)이 된다. 그런 문자가 하나라도 보이면 붙이지 않는다.
- `\set` 줄 끝에는 주석을 달 수 없다. psql 슬래시 명령은 `--`를 주석으로 보지 않아 값에 그대로 붙는다.

## SQL 실행 방법

[증빙 확인 기록](./evidence_verification.md)과 같은 방법으로 DB에 접속한다. 각 SQL 블록은 `\set` 줄만 바꿔 파일로 저장하고 `psql -f <파일>`로 실행한다. 한 줄씩 입력하다 오류가 나면 트랜잭션이 중단 상태로 남는다. 그때는 `ROLLBACK;`을 입력하고 처음부터 다시 한다. 예시 값은 일부러 형식에 맞지 않게 두었다. 바꾸지 않고 실행하면 DB가 거절하거나 아무것도 바꾸지 않는다.

## 키 만들기 (운영자 노트북)

```bash
KEY="nsuadm_$(openssl rand 32 | openssl base64 -A | tr '+/' '-_' | tr -d '=')"
printf %s "$KEY" | wc -c                                            # 50이어야 한다(접두사 7 + 43)
printf %s "$KEY" | openssl dgst -sha256 -hex | awk '{print $NF}'    # 이 64자 해시만 SQL 실행자에게 준다
```

- 키는 키체인에 저장할 때까지 이 셸 창의 변수 `KEY`에만 있다. 키 ID를 받아 저장할 때까지 창을 닫지 않는다.
- 키 원문은 어떤 명령의 인자로도 넘기지 않는다. 같은 노트북의 다른 프로세스가 명령행 인자를 볼 수 있다. `printf`는 셸 내장 명령이라 프로세스 목록에 나오지 않고, 파이프로 넘긴 값도 나오지 않는다.

## 키체인에 저장 (운영자 노트북, 키 ID를 받은 뒤)

키체인 항목은 키마다 따로 둔다(계정 이름 `<아이디>/<키 ID>`). 교체 중에도 이전 키 항목을 덮지 않는다.

```bash
ITEM='<내 GitHub 아이디>/<키 ID>'
printf 'add-generic-password -s nsu-admin-key -a %s -w %s\n' "$ITEM" "$KEY" | security -i
[ "$(security find-generic-password -s nsu-admin-key -a "$ITEM" -w)" = "$KEY" ] && unset KEY && echo saved
```

- `saved`가 나오면 저장한 값을 다시 읽어 맞춘 것이고, 셸 변수도 지웠다.
- `saved`가 나오지 않으면 `KEY`가 남아 있다. 창을 닫지 않고 원인을 찾는다. 이전 키는 폐기하지 않는다.

## 운영자 등록 SQL

```sql
\set ON_ERROR_STOP on
\set login 'CHANGE_ME'

BEGIN;
SET LOCAL lock_timeout = '5s';
INSERT INTO admin_operators (login, created_at)
VALUES (:'login', clock_timestamp());
COMMIT;
```

- `INSERT 0 1`이면 등록한 것이다.
- 이미 있는 아이디(대소문자만 다른 것 포함)는 유니크 제약으로, 형식 밖 아이디는 CHECK로 DB가 거절한다.

## 키 발급 SQL

```sql
\set ON_ERROR_STOP on
\set login 'CHANGE_ME'
\set digest 'CHANGE_ME'
\set days 30

BEGIN;
SET LOCAL lock_timeout = '5s';
INSERT INTO admin_api_keys (id, operator_login, key_digest, created_at, expires_at)
SELECT uuidv7(), o.login, decode(:'digest', 'hex'), now(), now() + make_interval(hours => (:'days')::int * 24)
FROM admin_operators o
WHERE o.login = :'login'
  AND o.disabled_at IS NULL
FOR SHARE OF o
RETURNING id, operator_login, expires_at;
COMMIT;
```

- `INSERT 0 1`이면 발급한 것이다. 돌려받은 `id`가 키 ID다. 작업 메모에 적는다.
- `INSERT 0 0`이면 그 아이디의 운영자가 없거나 비활성화됐다. 아이디의 대소문자를 확인한다.
- 해시가 16진수가 아니거나 64자가 아니면, 같은 해시가 이미 있으면, `days`가 90보다 크면 DB가 거절한다.
- `created_at`과 `expires_at`은 같은 기준 시각(`now()`, 트랜잭션 시작)에서 계산한다. 90일 상한 CHECK를 정확히 맞추려는 것이다.
- 수명은 일이 아니라 시간(`days` × 24)으로 더한다. 일로 더하면 세션 시간대의 일광절약시간에 따라 실제 길이가 한 시간 달라져, 다른 시간대 세션의 폐기 UPDATE가 CHECK(2160시간)에 걸릴 수 있다.
- `FOR SHARE OF o`는 운영자 행을 잠근다. 같은 때 "운영자 비활성화 SQL"이 돌면 둘 중 하나가 커밋될 때까지 다른 쪽이 기다린다. 발급이 먼저면 비활성화의 둘째 UPDATE가 새 키도 폐기하고, 비활성화가 먼저면 발급은 `INSERT 0 0`이다. 비활성 운영자에게 폐기되지 않은 키가 남지 않는다.

## 키 조회

```sql
\set login 'CHANGE_ME'

SELECT id, created_at, expires_at, revoked_at
FROM admin_api_keys
WHERE operator_login = :'login'
ORDER BY created_at DESC;
```

## 키 폐기 SQL

```sql
\set ON_ERROR_STOP on
\set key_id '00000000-0000-0000-0000-000000000000'

BEGIN;
SET LOCAL lock_timeout = '5s';
UPDATE admin_api_keys
SET revoked_at = clock_timestamp()
WHERE id = (:'key_id')::uuid
  AND revoked_at IS NULL
RETURNING id, operator_login, revoked_at;
COMMIT;
```

- `UPDATE 1`이면 폐기한 것이다. 다음 요청부터 401이다.
- `UPDATE 0`이면 이미 폐기됐거나 없는 키다. 같은 SQL을 두 번 실행해도 바뀌는 것이 없다. `UPDATE 0`은 폐기 완료가 아니다. "키 조회"로 그 키 ID 행이 있고 `revoked_at`이 채워졌는지 확인한다. 행이 없으면 키 ID를 잘못 넣은 것이다. 바른 ID로 다시 한다.

## 운영자 비활성화 SQL

```sql
\set ON_ERROR_STOP on
\set login 'CHANGE_ME'

BEGIN;
SET LOCAL lock_timeout = '5s';
UPDATE admin_operators
SET disabled_at = clock_timestamp()
WHERE login = :'login'
  AND disabled_at IS NULL;
UPDATE admin_api_keys
SET revoked_at = clock_timestamp()
WHERE operator_login = :'login'
  AND revoked_at IS NULL;
COMMIT;
```

- 첫 문장이 `UPDATE 1`이면 비활성화한 것이다. 둘째 문장의 숫자는 함께 폐기한 키 수다.
- 첫 문장이 `UPDATE 0`이면 이미 비활성화됐거나 없는 아이디다. 다시 실행해도 바뀌는 것이 없다.

## 터널로 확인 (운영자 노트북)

```bash
# 창 하나: 노트북 127.0.0.1:18081 → 서버 루프백의 관리자 포트(서버의 ADMIN_SERVER_PORT 값). <내 SSH 계정>은 운영자마다 따로 있는 계정이다
# 노트북 18081을 다른 프로그램이 쓰고 있으면 ExitOnForwardFailure 때문에 ssh가 바로 끝난다. 그때는 키를 보내지 않는다
ssh -N -o ExitOnForwardFailure=yes -L 127.0.0.1:18081:127.0.0.1:<관리자 포트> <내 SSH 계정>@<서버>

# 다른 창: 확인할 키의 키체인 항목으로 없는 아티스트 ID를 부른다. 키는 표준 입력으로 curl에 넘긴다
ITEM='<내 GitHub 아이디>/<키 ID>'
# 노트북 18081에서 listen하는 프로그램이 ssh 하나일 때만 키를 보낸다. 다른 프로그램이면 키가 그쪽으로 간다
if [ "$(lsof -nP -iTCP@127.0.0.1:18081 -sTCP:LISTEN -Fc | sed -n 's/^c//p' | sort -u)" != ssh ]; then
  echo "127.0.0.1:18081이 ssh 터널이 아니다 (키를 보내지 않는다. 판정하지 않는다)"
elif K=$(security find-generic-password -s nsu-admin-key -a "$ITEM" -w); then
  printf 'Authorization: Bearer %s\n' "$K" | curl -s -H @- -w '\n%{http_code}\n' \
    http://127.0.0.1:18081/api/admin/v1/artists/00000000-0000-0000-0000-000000000000
else
  echo "키체인 항목이 없다: $ITEM (판정하지 않는다)"
fi
unset K
```

- 판정 규칙: 앞 단계가 실패하면(ssh 터널이 아님, 키체인 항목 없음, 폐기 SQL의 `UPDATE 0`) 뒤의 응답으로 판정하지 않는다. 기대한 신호가 모두 있을 때만 성공이다. 빈 입력·빈 본문으로도 나오는 응답(401, 본문 없는 404)만으로는 성공으로 보지 않는다.
- 성공은 하나뿐이다: 마지막 줄이 `404`이고 그 위 본문의 `code`가 `ARTIST_NOT_FOUND`다. 이 확인도 접속기록 한 행을 남긴다.
- `404`인데 본문이 비었으면 공개 포트에 닿은 것이다. 터널의 서버 쪽 포트를 확인한다. 성공이 아니다.
- `401`이면 키가 인증되지 않았다. 해시를 잘못 넘겼거나, 키가 폐기·만료됐거나, 운영자가 비활성화됐다. 폐기 확인에서는 키체인에서 그 키를 읽은 뒤의 `401`이고, 폐기 SQL이 `UPDATE 1`이었거나 "키 조회"에서 그 키 ID 행의 `revoked_at`이 채워져 있을 때만 폐기 확인으로 본다.
- 연결이 안 되면 터널과 관리자 포트 설정을 확인한다. 공개 주소(nginx)로는 관리자 API에 닿지 않는다.
- 터널은 동시에 하나만 연다. 다른 노트북이나 다른 장소에서 새로 열 때는 앞의 터널을 먼저 닫는다. 조회의 접속지를 SSH 접속 기록 하나로 정하기 위해서다(ADR 질문 03).

## 키가 샜을 때

1. "키 폐기"를 바로 한다.
2. 그 키로 남은 접속기록을 본다. 운영자 본인이 한 요청이 아닌 것이 있으면 팀에 알리고 대상 아티스트를 적어 둔다.

```sql
\set key_id '00000000-0000-0000-0000-000000000000'

-- 이 키로 남은 요청 수, 조회한 아티스트 수, 처음과 마지막 시각
SELECT count(*) AS requests, count(DISTINCT subject_user_id) AS subjects, min(occurred_at), max(occurred_at)
FROM admin_access_records
WHERE api_key_id = (:'key_id')::uuid;

-- 전체 기록
SELECT occurred_at, route, subject_user_id, request_id
FROM admin_access_records
WHERE api_key_id = (:'key_id')::uuid
ORDER BY occurred_at, id;
```

- 마지막 SQL은 그 키의 기록을 모두 돌려준다. 키 하나는 최대 90일이라 행 수가 한정된다. 앞의 `requests`와 돌려받은 행 수가 같은지 본다.

## 접속기록 점검 (월 1회)

고시 제8조 ②는 접속기록을 정기적으로 점검하게 한다. 주기는 내부 관리계획이 정한다. 이 절차는 매월 첫 주에 지난 한 달을 본다. 조회만 한다. 조회는 DB 기본 `statement_timeout`(NSU-155)을 따른다. 시간을 넘어 취소되면 기간을 나눠 다시 본다.

```sql
\set from '2026-12-01'
\set to '2027-01-01'

-- 1) 운영자별 요청 수와 조회한 아티스트 수
SELECT operator_login, count(*) AS requests, count(DISTINCT subject_user_id) AS subjects
FROM admin_access_records
WHERE occurred_at >= (:'from')::timestamp AT TIME ZONE 'Asia/Seoul'
  AND occurred_at <  (:'to')::timestamp AT TIME ZONE 'Asia/Seoul'
GROUP BY operator_login
ORDER BY requests DESC;

-- 2) 하루에 아티스트 20명 이상을 조회한 날
SELECT operator_login, (occurred_at AT TIME ZONE 'Asia/Seoul')::date AS day,
       count(DISTINCT subject_user_id) AS subjects
FROM admin_access_records
WHERE occurred_at >= (:'from')::timestamp AT TIME ZONE 'Asia/Seoul'
  AND occurred_at <  (:'to')::timestamp AT TIME ZONE 'Asia/Seoul'
GROUP BY 1, 2
HAVING count(DISTINCT subject_user_id) >= 20
ORDER BY subjects DESC;

-- 3) 폐기·만료 뒤 시각이거나 키 주인과 다른 운영자로 남은 기록(보통 0행. 진행 중 요청은 잡힐 수 있다, 아래 판정)
SELECT r.id, r.request_id, r.operator_login, r.api_key_id, r.occurred_at
FROM admin_access_records r
JOIN admin_api_keys k ON k.id = r.api_key_id
WHERE r.occurred_at >= k.expires_at
   OR (k.revoked_at IS NOT NULL AND r.occurred_at >= k.revoked_at)
   OR k.operator_login <> r.operator_login;

-- 4) 7일 안에 만료되는 키(교체 안내)
SELECT operator_login, id, expires_at
FROM admin_api_keys
WHERE revoked_at IS NULL
  AND expires_at > now()
  AND expires_at < now() + INTERVAL '7 days'
ORDER BY expires_at;
```

- 1)·2)에서 그 운영자가 한 일로 설명되지 않는 요청이 있으면 그 운영자에게 확인한다. 설명되지 않으면 "키가 샜을 때"를 한다.
- 3)은 보통 0행이다. 다만 키가 폐기·만료되기 직전에 인증을 통과한 요청(진행 중 요청)은 그 직후에 접속기록을 남겨 3)에 잡힐 수 있다. 인증과 기록 저장 사이에 DB 연결과 저장 시간이 끼기 때문이다. 3)의 행은 아래로 판정한다.
  - 키 주인과 운영자가 다른 행은 진행 중 요청일 수 없다. 바로 팀에 알리고 "키가 샜을 때"를 한다.
  - 폐기·만료 뒤 시각인 행은 아래 셋을 모두 확인한다.
    1. `occurred_at`이 폐기·만료 시각 뒤 1분 안이다. DB 응답 대기 상한(30초, NSU-155)과 앱·DB 시계 차이(몇 초)를 더한 여유다.
    2. 서버 로그에 같은 `requestId`(= `request_id`)의 요청 완료 줄이 있고, 경로와 시각이 그 행과 맞는다.
    3. 그 운영자의 SSH 세션(NSU-129)이 폐기·만료 시각 전에 열려 그 행의 시각까지 이어졌다.
  - 셋 다 맞으면 진행 중 요청으로 판정한다. 점검 결과에 요청 ID와 세 가지 확인 결과를 남긴다.
  - 하나라도 맞지 않거나, 같은 키로 1분 뒤의 행이 더 있으면 인증이 폐기·만료를 놓쳤을 수 있다. 팀에 알리고 원인을 찾는다.
- 접속지는 SSH 접속 기록(운영자별 계정, 출발 IP, 접속·종료 시각, NSU-129)에서 같은 시각의 세션으로 확인한다.
- 운영자마다 지난 달 SSH 세션을 보고, 출발 IP가 다른 세션이 겹친 시간을 찾는다. 겹친 구간마다 아래 "겹친 시간의 요청" SQL로 요청을 한 행씩 뽑는다. 요청마다 운영자에게 어느 기기·장소에서 한 요청인지 확인한다. 점검 결과에 요청 ID, 후보 IP, 확인 결과를 요청마다 남긴다. 확인되지 않은 요청이 있으면 "키가 샜을 때"를 한다.

```sql
-- 겹친 시간의 요청(겹친 구간마다 실행)
\set login 'CHANGE_ME'
\set overlap_from '2026-12-01 00:00:00'
\set overlap_to '2026-12-01 00:00:00'

SELECT request_id, occurred_at, api_key_id, route, subject_user_id
FROM admin_access_records
WHERE operator_login = :'login'
  AND occurred_at >= (:'overlap_from')::timestamp AT TIME ZONE 'Asia/Seoul'
  AND occurred_at <  (:'overlap_to')::timestamp AT TIME ZONE 'Asia/Seoul' + INTERVAL '1 second'
ORDER BY occurred_at, id;
```
- 점검 결과 한 줄(날짜, 점검자, 이상 유무)을 남긴다. 남길 곳과 보관 기간은 NSU-203이 접속기록 보관과 함께 정한다.
