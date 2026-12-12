# 게시글 내리기 (신고와 창구 요청)

게시글 신고나 작성자의 창구 요청을 받으면, 운영자가 접수 뒤 24시간 안에 아래 SQL로 글 하나를 지운다. 지운 글은 작성자가 지운 글(14 §6)과 같은 상태가 되고 되살릴 수 없다.

- 근거: [ADR board_posts/02](../adr/board_posts/02_board_post_edit.md) 결정 13(2026-12-12 사용자 결정), [14 게시판 API](../api/14_board_posts.md) §2·§6·§9
- 신고 API, 관리자 삭제 API, 숨김(임시조치), 이의 제기는 만들지 않는다. NSU-193이 만든다. 그 전까지는 이 문서가 유일한 경로다.
- 이 문서는 `edited_at` 열(V35, NSU-220)이 있는 DB를 기준으로 쓴다. 그 열이 없는 DB(NSU-220이 배포되기 전)에서는 네 SQL에서 `edited_at`을 뺀다: "대상 찾기"의 `SELECT` 목록, "작성자 요청의 본인 확인과 대상"의 글 목록 `SELECT`, "삭제 SQL"의 `edited_at = NULL,` 줄, "삭제 뒤 확인"의 `num_nulls` 인자. 그때 확인 기준은 `emptied = 3`이다. "정정 SQL"은 `edited_at`을 채우므로 그 열이 있는 DB에서만 쓴다. 정정 기한(10일) 안에 NSU-220을 배포한 뒤 처리한다.
- SQL은 시연 서버에서 `sudo /opt/nsu-demo/bin/psql.sh --write`로 접속해 실행한다. 일회성 컨테이너라 접속을 끝내면 `psql` 명령 기록(`~/.psql_history`)도 컨테이너와 함께 지워진다. 운영자 PC 등 다른 `psql`로 실행하지 않는다.
- 백업에서 복원한 DB에 붙을 때는 [runbook demo_aws_setup](./demo_aws_setup.md) 7-5처럼 `POSTGRES_HOST`를 복원본으로 바꾼 환경 파일 사본을 `NSU_ENV_FILE`로 주어 `psql.sh --write`를 실행한다. SQL을 실행하기 전에 `\conninfo`로 붙은 호스트가 복원본인지 확인한다.

## 쓰는 때

| 요청 | 보내는 사람 | 처리 |
|---|---|---|
| 게시글 신고 | 누구나 | 아래 "판단 기준"의 사유에 해당하면 지운다 |
| 정지된 작성자의 삭제 요청 | 작성자 본인 | 아래 "작성자 요청의 본인 확인과 대상" 뒤 지운다(14 §2 "상태가 바뀐 뒤의 기한") |
| 정지된 작성자의 정정 요구 | 작성자 본인 | 아래 "작성자 요청의 본인 확인과 대상" 뒤 작성자가 보낸 문구로 그 부분만 고친다("정정 SQL"). 글을 지우지 않는다 |

- 정지되지 않은 작성자는 앱에서 직접 고치거나 지운다. 창구로 오면 그 방법을 안내한다.
- 정지된 작성자도 가진 Access Token이 끝나기 전에는 앱에서 지울 수 있다. 창구로 온 요청은 토큰 기한과 관계없이 이 문서로 처리한다.
- 기한: 신고와 삭제 요청은 접수 뒤 24시간이다. 정정 요구는 처리방침의 열람·정정·삭제 기한(10일)을 따른다. 작성자와 문구를 주고받는 시간이 들기 때문이다.

## 접수 창구

- [외부 계정 신고 runbook](./external_account_takedown.md#접수-창구)과 같은 팀 메일 창구로 받는다. 주소는 그 문서에만 적는다.
- 메일을 받은 시각이 접수 시각이다. 24시간은 이 시각부터 센다.

## 판단 기준

SSOT `CMT-047`(댓글 신고 사유 예)의 목록을 게시판에 맞춰 쓴다. "행사와 관계없는 내용"만 "게시판과 관계없는 내용"으로 바꿨다: 욕설, 스팸, 광고, 사칭, 개인정보 노출, 저작권 침해, 성희롱, 명예훼손, 게시판과 관계없는 내용, 기타.

- 신고만으로 글을 가리거나 지우지 않는다(자동 숨김 없음). 운영자가 글을 읽고 사유에 해당한다고 판단할 때만 지운다.
- 사유에 해당하지 않으면 지우지 않는다. 신고자에게 그렇게 회신하고 기록을 닫는다.
- 신고 뒤 작성자가 글을 고쳐 사유가 없어졌으면 지우지 않는다. 신고 당시 내용은 남기지 않으므로(아래 "기록") 지금 내용으로 판단한다.
- 지우면 되살릴 수 없다. 판단이 서지 않으면 NSU-129 담당과 함께 정한다.
- 판단하지 않은 채 지우지 않는다. 24시간 안에 판단하지 못하면 NSU-129 담당에게 넘기고, 신고자에게 판단 중이라고 회신한 뒤 판단하는 대로 처리한다. 지운 글은 되살릴 수 없고, 작성자 알림은 사유에 해당한다고 판단했다는 뜻이기 때문이다.

## 처리 순서

1. [창구 요청 기록](./demo_reset.md#창구-요청-기록)에 접수 시각과 요청 종류(신고면 사유, 아니면 "작성자 삭제 요청"·"작성자 정정 요구")를 적는다.
2. 신고면 "대상 찾기"로, 작성자 요청이면 "작성자 요청의 본인 확인과 대상"으로 글 `id`를 정하고, 기록에 글 `id`를 적는다. 찾지 못하면 이미 지운 글이다. 보낸 사람에게 그렇게 회신하고 끝낸다.
3. 신고면 "판단 기준"으로 정한다. 정정 요구면 "정정 SQL"의 미리 보기로 고칠 곳과 결과를 확인한다.
4. 지우거나 고치기로 정했으면 SQL을 실행하기 전에 기록의 결과를 "삭제 승인"이나 "정정 승인"으로 적고, 처리 시각을 적는다(삭제는 그때 시각, 정정은 미리 보기의 `checked_at`). 실행 뒤 기록하기 전에 장애가 나도 복원 뒤 다시 지울 목록에 들어가게 하기 위해서다("백업에서 복원한 뒤").
5. "삭제 SQL"(정정 요구면 "정정 SQL")을 실행하고 결과를 확인한 뒤 기록의 결과를 "지움"이나 "고침"으로 바꾼다. 처리 시각도 그때 시각(`COMMIT`을 확인한 뒤)으로 고쳐 적는다. 복원 때 이 시각으로 복원본에 든 건을 가린다("백업에서 복원한 뒤").
6. 작성자에게 알린다("작성자 알림"). 작성자가 직접 요청한 경우는 처리 완료 회신으로 대신한다.
7. 보낸 사람에게 처리 결과를 회신한다. 결과가 "지우지 않음"이나 "이미 지운 글"이면 회신한 시각을 처리 시각에 적는다.

## 기록

[창구 요청 기록](./demo_reset.md#창구-요청-기록)에 다음 다섯만 적는다.

| 항목 | 예 |
|---|---|
| 글 `id` | `0193a0c4-…` |
| 요청 종류 | `CMT-047` 사유 하나, 또는 작성자 삭제 요청·작성자 정정 요구 |
| 접수 시각 | 메일을 받은 시각 |
| 결과 | 삭제 승인·정정 승인(SQL 실행 전) / 지움 / 고침 / 지우지 않음 / 이미 지운 글 |
| 처리 시각 | 승인 때는 SQL 실행 전 시각(삭제는 그때 시각, 정정은 미리 보기의 `checked_at`). "지움"·"고침"으로 바꿀 때 `COMMIT`을 확인한 뒤의 시각으로 고쳐 적는다. "지우지 않음"·"이미 지운 글"은 회신한 시각 |

- 글의 제목·본문 사본은 남기지 않는다(2026-12-12 사용자 결정). 신고자의 연락처와 보낸 내용, 작성자가 보낸 정정 문구, 작성자에게 보낸 알림 메일은 창구 메일함에만 있다. 저장소, 이슈, Slack에 옮기지 않는다.
- 보관과 파기는 [창구 요청 기록](./demo_reset.md#창구-요청-기록)의 기준을 따른다.

## 대상 찾기

읽기만 하는 조회다. 신고자가 준 게시글 주소에서 글 `id`(UUID)를 뽑는다.

신고자가 준 값은 믿을 수 없는 입력이다. SQL 문장에 붙여 넣지 않고 `\set` 변수로 넘긴다. 붙이기 전에 값이 36자이고 0~9, a~f, `-`만으로 되어 있는지 눈으로 확인한다. 대문자(A~F)가 있으면 소문자로 바꿔 붙인다. 작은따옴표(`'`)나 역슬래시(`\`)가 하나라도 보이면 붙이지 말고 신고자에게 주소를 다시 받는다. `\set` 줄 끝에는 주석을 달지 않는다([외부 계정 신고 runbook](./external_account_takedown.md#대상-찾기)과 같은 이유다).

```sql
\set post_id '00000000-0000-0000-0000-000000000000'

SELECT id, xmin AS row_version, author_id, category, title, body, created_at, edited_at, deleted_at
FROM board_posts
WHERE id = (:'post_id')::uuid;
```

- 한 줄이 나오고 `deleted_at`이 비어 있으면 대상이다. 제목과 본문을 읽고 "판단 기준"으로 정한다.
- `row_version`(숫자)을 적어 둔다. "삭제 SQL"은 이 값이 그대로인 행만 지운다. 판단한 뒤 작성자가 글을 고쳤으면 지우지 않고 다시 판단하게 하기 위해서다. 같은 내용으로 다시 저장하거나 잠그기만 한 수정은 이 값을 바꾸지 않는다(ADR 02 결정 5·6).
- `deleted_at`이 있으면 이미 지운 글이다. 2번의 "찾지 못하면"과 같이 처리한다.
- 신고자가 주소 없이 제목만 보냈으면 주소를 다시 받는다. 제목은 여러 글이 같을 수 있어 대상을 하나로 정하지 못한다. 작성자 요청은 주소가 없어도 된다(아래 절).

## 작성자 요청의 본인 확인과 대상

삭제 요청과 정정 요구는 보낸 사람이 그 글의 작성자임을 확인한 뒤에만 처리한다.

- 보낸 메일 주소가 가입 이메일과 같다는 것만으로 본인으로 보지 않는다. 보낸 사람 주소는 꾸밀 수 있다.
- 운영자가 가입 연락처로 따로 연락해 확인한다([runbook ai_consent_withdrawal](./ai_consent_withdrawal.md) 2번과 같은 방식). 연락에는 그 계정의 지우지 않은 글 목록(작성 날짜와 제목)과 요청 내용을 적는다. 작성자가 그 연락처로 대상 글 하나와 요청을 확인해 답하면 진행한다. 확인한 방법과 시각은 창구 메일함에 남는다.
- 정지된 작성자는 앱에서 목록·상세를 볼 수 없고, 화면 주소에 글 `id`가 없을 수 있다. 그래서 글 주소를 요구하지 않고, 가입 이메일로 계정을 찾아 후보를 보여 준다.

요청 메일에 적힌 가입 이메일은 믿을 수 없는 값이라 `\set`으로 적지 않고 `\prompt`로 받는다. `\prompt` 줄을 먼저 하나만 입력하고, 안내가 나오면 이메일 한 줄을 그대로 붙여 넣는다. `\prompt`는 입력을 해석하지 않으므로 따옴표·역슬래시·백틱이 있어도 고치지 않고 그대로 붙인다. 그다음 나머지 SQL을 붙여 넣는다. 값은 `\bind` 매개변수로만 쓰이고, 조회가 가입 때와 같이 앞뒤 공백을 지우고 소문자로 바꿔 비교한다(signup-terms §1.3).

- 계정 조회의 `status`가 `SUSPENDED`일 때만 정정 요구를 이 문서로 처리한다. 그 밖이면 앱에서 고치도록 안내한다. 정정 SQL도 이 `author_id`와 정지 상태를 조건으로 건다.

```sql
\prompt '가입 이메일: ' author_email

SELECT u.id AS author_id, u.email, u.phone, u.status
FROM users u
WHERE u.email = lower(btrim($1::text))
\bind :author_email \g

SELECT p.id, p.xmin AS row_version, p.category, p.title, p.created_at, p.edited_at
FROM board_posts p
JOIN users u ON u.id = p.author_id
WHERE u.email = lower(btrim($1::text))
  AND p.deleted_at IS NULL
ORDER BY p.created_at DESC
\bind :author_email \g
```

- 첫 조회가 한 줄이 아니면 계정을 찾지 못한 것이다. 보낸 사람에게 가입 이메일을 다시 받는다.
- 확인 연락은 첫 조회의 `email`이나 `phone`으로 보낸다. 요청 메일의 보낸 사람 주소로 답장하는 것은 확인이 아니다.
- 다음 단계는 요청 종류로 나뉜다. 삭제 요청이면 작성자가 고른 글의 `id`와 `row_version`을 "삭제 SQL"에 넣는다. 정정 요구면 "삭제 SQL"을 쓰지 않고, 그 글의 `id`로 "정정 SQL"의 미리 보기부터 한다.

## 삭제 SQL

글 하나를 작성자 삭제(14 §6)와 같은 상태로 만든다. 제목·본문·내용 해시·수정 시각을 비우고 `deleted_at`을 채운다. 행은 지우지 않는다. 같은 키로 다시 보낸 작성이 `404`를 받으려면 키가 남아야 하기 때문이다(14 §8.1).

`\set` 두 줄만 바꿔서 `psql`로 실행한다. 조건이 기본 키와 행 버전이라 한 번에 한 글만, 판단한 그 내용일 때만 지운다. `row_version`은 숫자만 붙인다.

```sql
\set ON_ERROR_STOP on
\set post_id '00000000-0000-0000-0000-000000000000'
\set row_version '0'

BEGIN;
SET LOCAL lock_timeout = '5s';
UPDATE board_posts
SET title = NULL,
    body = NULL,
    request_hash = NULL,
    edited_at = NULL,
    deleted_at = now()
WHERE id = (:'post_id')::uuid
  AND xmin = (:'row_version')::xid
  AND deleted_at IS NULL;
COMMIT;
```

- `UPDATE 1`이면 지운 것이다.
- `UPDATE 0`이면 아무것도 바뀌지 않았다. "대상 찾기"를 다시 실행해 이유를 가린다.
  - `deleted_at`이 있으면 그사이 작성자가 지운 것이다. 기록의 결과를 "이미 지운 글"로 바꾸고 7번으로 간다.
  - `row_version`이 달라졌으면 판단한 뒤 작성자가 글을 고친 것이다. 신고면 3번으로 돌아가 지금 내용으로 다시 판단한다(사유가 없어졌으면 결과를 "지우지 않음"으로 바꾼다). 작성자 요청이면 새 `row_version`으로 다시 실행한다.
- 작성자가 그 글을 고치는 중이면 이 문장이 그 커밋을 기다린다. 커밋되면 행 버전이 바뀌어 `UPDATE 0`이 된다(위). 5초 안에 잠금을 얻지 못하면 실패하고 아무것도 바뀌지 않는다. 같은 `psql` 접속에서 `ROLLBACK;`을 실행해 실패한 트랜잭션을 끝낸 뒤 다시 실행한다.

## 삭제 뒤 확인

```sql
SELECT id, deleted_at, num_nulls(title, body, request_hash, edited_at) AS emptied
FROM board_posts
WHERE id = (:'post_id')::uuid;
```

- `deleted_at`이 있고 `emptied`가 `4`이면 끝이다.
- 목록과 상세(14 §13)는 다음 조회부터 이 글을 보여 주지 않는다. 캐시가 없어 따로 할 일은 없다.

## 정정 SQL

토큰이 만료된 정지 작성자 본인의 정정 요구에만 쓴다(2026-12-12 사용자 결정). 작성자가 보낸 문구로 제목이나 본문의 한 군데만 바꾼다. 그 밖에는 운영자가 글을 고치지 않는다(ADR 02 결정 1).

- 작성자에게 받을 것: 고칠 칸(제목·본문), 지금 문구 그대로(한 줄), 새 문구(한 줄). 여러 군데면 한 군데씩 따로 실행한다. 같은 글의 다음 정정은 앞 건의 결과가 "고침"이 된 뒤에 한다.
- 문구는 작성자가 보낸 믿을 수 없는 값이라 `\set`으로 적지 않고 `\prompt`로 받아 `\bind`로 넘긴다. 미리 보기와 정정 모두 `\set` 줄(글 `id`, 작성자 `id`, 행 버전, 칸)을 먼저 붙여 넣고, `\prompt` 줄은 하나씩 입력해 안내가 나오면 문구 한 줄을 그대로 붙여 넣은 뒤, 나머지 SQL을 붙여 넣는다. 블록을 한 번에 붙여 넣으면 다음 줄이 문구로 들어간다. `\prompt`는 입력을 해석하지 않으므로 따옴표·역슬래시·백틱을 고치지 않는다. 줄바꿈이 든 문구는 받지 않고 줄마다 나눠 달라고 한다.
- 문구는 한 줄에 1,000자 이하만 받는다. 대화식 `psql`의 `\prompt`는 터미널에서 한 줄을 4,095바이트까지만 읽고 나머지를 알리지 않고 버리는데, UTF-8 한 글자는 최대 4바이트라 1,000자(최대 4,000바이트)면 잘리지 않는다. 더 길면 실행하지 않고, 작성자에게 1,000자 이하의 여러 군데로 나눠 달라고 해 한 군데씩 처리하거나, 그 부분을 가리거나 글을 지우는 쪽을 제안한다.
- `\set`으로 넣는 값은 운영자가 형식을 확인한 것뿐이다(글 `id`·작성자 `id`는 UUID, 행 버전은 숫자, 칸은 `title`·`body`).
- 문구가 개인정보일 수 있어 사본을 남기지 않는다. `\bind`로 넘긴 값은 SQL 문장에 들어가지 않아 DB 로그(오류가 난 문장 포함)에 남지 않는다(RDS 매개변수 그룹의 `log_statement = none`·`log_min_duration_statement = -1`, 기본값 `log_parameter_max_length_on_error = 0`). 정정 `UPDATE`는 V24 제약과 같은 조건을 먼저 걸러, 제약 오류(오류 내용에 행 전체가 실린다) 대신 `UPDATE 0`으로 끝난다. 명령 기록은 일회성 컨테이너와 함께 지워진다(머리말).
- 분류는 바꾸지 않는다. 내용 해시(`request_hash`)는 앱의 수정과 같이 그대로 둔다(ADR 02 결정 8). `edited_at`은 지금 시각이 된다.
- 새 문구가 사실인지 확인할 수 없거나 작성자가 새 문구를 주지 않으면, 같은 SQL에서 새 문구를 `(작성자 요청으로 가림)`으로 두어 그 부분만 가리거나 글 삭제를 제안한다. 어느 쪽인지 작성자에게 묻고 회신에 적는다.

먼저 미리 보기로 결과를 확인한다. 읽기만 한다.

```sql
\set post_id '00000000-0000-0000-0000-000000000000'
\set field 'body'
\prompt '지금 문구: ' old_text
\prompt '새 문구: ' new_text

SELECT id, row_version, now() AS checked_at, matches, new_present, corrected, char_length(corrected) AS corrected_length
FROM (
    SELECT id,
           xmin AS row_version,
           CASE WHEN strpos(target, $3::text) = 0 THEN 0 WHEN strpos(substr(target, strpos(target, $3::text) + 1), $3::text) = 0 THEN 1 ELSE 2 END AS matches,
           strpos(target, $4::text) > 0 AS new_present,
           replace(target, $3::text, $4::text) AS corrected
    FROM (
        SELECT id, xmin, CASE $2::text WHEN 'title' THEN title WHEN 'body' THEN body END AS target
        FROM board_posts
        WHERE id = $1::uuid
          AND deleted_at IS NULL
    ) t
) u
\bind :post_id :field :old_text :new_text \g
```

- `matches`가 `1`이어야 한다. `0`이면 문구가 지금 글과 다르고, `2`면 겹치는 자리('111'의 '11')를 포함해 놓일 수 있는 곳이 둘 이상이라 정할 수 없다. 작성자에게 문구를 다시 받는다.
- `new_present`는 새 문구가 지금 글에 이미 있는지다. 처음 정정할 때는 참고만 하고, 복원 뒤 다시 적용할지 가릴 때 쓴다("백업에서 복원한 뒤" 4번).
- `corrected`를 눈으로 읽어 요구한 대로인지 본다. `corrected_length`가 제목은 100, 본문은 3000 이하여야 한다.
- 고치기로 정했으면 `row_version`을 정정 SQL에, `checked_at`을 기록의 처리 시각에 적는다(처리 순서 4번).

그다음 정정한다.

```sql
\set ON_ERROR_STOP on
\set post_id '00000000-0000-0000-0000-000000000000'
\set author_id '00000000-0000-0000-0000-000000000000'
\set row_version '0'
\set field 'body'
\prompt '지금 문구: ' old_text
\prompt '새 문구: ' new_text

BEGIN;
SET LOCAL lock_timeout = '5s';
UPDATE board_posts p
SET title = CASE c.field WHEN 'title' THEN c.corrected ELSE p.title END,
    body = CASE c.field WHEN 'body' THEN c.corrected ELSE p.body END,
    edited_at = now()
FROM (
    SELECT id,
           $3::text AS field,
           CASE WHEN strpos(target, $4::text) = 0 THEN 0 WHEN strpos(substr(target, strpos(target, $4::text) + 1), $4::text) = 0 THEN 1 ELSE 2 END AS matches,
           replace(target, $4::text, $5::text) AS corrected
    FROM (
        SELECT id, CASE $3::text WHEN 'title' THEN title WHEN 'body' THEN body END AS target
        FROM board_posts
        WHERE id = $1::uuid
    ) t
) c
WHERE p.id = c.id
  AND p.xmin = $2::xid
  AND p.deleted_at IS NULL
  AND p.author_id = $6::uuid
  AND EXISTS (SELECT 1 FROM users u WHERE u.id = p.author_id AND u.status = 'SUSPENDED')
  AND $4::text <> ''
  AND $4::text <> $5::text
  AND c.matches = 1
  AND c.corrected !~ '^\s|\s$'
  AND char_length(btrim(c.corrected)) >= 1
  AND CASE c.field
        WHEN 'title' THEN char_length(c.corrected) <= 100 AND c.corrected !~ '[\x01-\x1f\x7f-\x9f\u2028\u2029]'
        WHEN 'body' THEN char_length(c.corrected) <= 3000 AND c.corrected !~ '[\x01-\x08\x0b-\x1f\x7f-\x9f]'
        ELSE false
      END
RETURNING p.id, p.edited_at
\bind :post_id :row_version :field :old_text :new_text :author_id \g
COMMIT;
```

- `UPDATE 1`이면 고친 것이다. 미리 보기를 다시 실행하면 `matches`가 `0`이고 상세 화면에 새 문구가 보인다.
- `UPDATE 0`이면 아무것도 바뀌지 않았다. 조건 하나가 맞지 않은 것이다: 작성자 `id`가 다르거나 작성자가 정지 상태가 아님, 지운 글, 그사이 고친 글(행 버전이 다름), 칸 이름이 틀림, 문구가 비었거나 새 문구와 같음, 문구가 한 번이 아님, 고친 값의 앞뒤가 공백이거나 비었음, 제목 100자·본문 3000자를 넘음, 제어 문자(제목은 탭과 U+2028·U+2029 포함)가 듦. "대상 찾기"와 미리 보기로 이유를 가리고, 문구 문제면 작성자에게 다시 받는다.
- 오류(잠금 대기 5초 초과, 잘못된 `post_id`)면 아무것도 바뀌지 않는다. 같은 `psql` 접속에서 `ROLLBACK;`을 실행한 뒤 다시 실행한다.
- 앱의 수정과 다른 점: 앱은 앞뒤의 보이지 않는 글자까지 정리하지만(`UserText`), 이 SQL은 앞뒤 공백만 거절하고 나머지는 V24 제약과 같은 조건과 미리 보기의 눈 확인에 맡긴다.

## 작성자 알림

신고로 지웠으면 작성자의 가입 이메일로 알린다. 지운 사실과 신고 종류만 쓴다. 신고한 사람의 정보와 글 내용은 쓰지 않는다.

```sql
SELECT u.email
FROM board_posts p
JOIN users u ON u.id = p.author_id
WHERE p.id = (:'post_id')::uuid;
```

> 제목: [CLAP SOUND] 게시글을 지웠어요
>
> 안녕하세요.
>
> 자유게시판에 쓰신 글({작성 날짜})이 {신고 종류} 신고에 해당해 서비스에서 지웠어요. 지운 글은 되살릴 수 없어요. 계정과 다른 글은 그대로예요.

- 이의 제기 경로는 아직 없다(NSU-193). 알림에 이의 제기 안내를 넣지 않는다. 회신이 오면 창구 요청 기록에 적고 NSU-193 담당에게 알린다.

## 백업에서 복원한 뒤

DB를 백업으로 되돌리면 복원 기준점(특정 시점 복원이면 그 시각, 스냅샷이면 만든 시각) 뒤에 지우거나 고친 글이 이전 내용으로 돌아간다. 복원한 DB에서 게시판을 다시 열기 전에 다음을 한다. 판정은 한 가지 순서로만 한다: 복원 기준점과 대조 → 기준점 뒤의 건만 글 내용으로 판정 → 판단이 서지 않으면 사람이 정한다.

1. 복원 기준점을 적는다.
2. [창구 요청 기록](./demo_reset.md#창구-요청-기록)에서 다시 볼 건을 고른다.
   - "삭제 승인"·"정정 승인": 시각과 관계없이 모두 고른다. 실행했는지 알 수 없다.
   - "지움"·"고침"·"이미 지운 글": 처리 시각이 복원 기준점 10분 전 뒤인 건만 고른다. 그보다 앞서 끝난 건은 복원본에 들어 있다(처리 순서 5번에서 `COMMIT` 뒤 시각을 적는다). 10분은 운영자 시계와 기준점의 차이를 덮는 여유다.
3. 고른 건을 처리 시각 순서로 한 건씩 한다. 같은 글의 건이 여럿이면 앞 건을 끝낸 뒤 다음 건을 본다. 다시 본 건은 새로 처리한 건으로 다룬다: 아래 판정을 끝낸 뒤 결과가 그대로여도 처리 시각을 그때 시각(SQL을 실행했으면 `COMMIT`을 확인한 뒤)으로 고쳐 적는다. 다음 복원이 이 시각으로 그 복원본에 이 처리가 들어 있는지 가리기 때문이다.
   - 작성자 삭제 요청(삭제 승인·지움·이미 지운 글)과 신고의 "지움": "삭제 SQL"에서 `AND xmin = ...` 줄을 빼고 실행하고 "지움"으로 둔다. 이미 지운 글은 `UPDATE 0`이다.
   - 신고의 "삭제 승인"·"이미 지운 글": "대상 찾기"로 다시 읽는다. `deleted_at`이 있으면 판단하지 않고 "이미 지운 글"로 두고 처리 시각을 그때 시각으로 적는다. 누가 지웠는지 알 수 없어서다(운영자가 지운 뒤 기록 전에 멈춘 건일 수도, 신고 전에 작성자가 지운 건일 수도 있다). 이 건은 다음 복원 목록에 남아, 글이 살아 돌아오면 그때 내용을 심사한다. 지워지지 않았으면 "판단 기준"으로 지금 내용을 판단한다. 사유가 있으면 새 `row_version`으로 "삭제 SQL"(`xmin` 줄 포함)을 실행해 "지움"으로, 없으면 "지우지 않음"으로 바꾼다.
   - 정정("정정 승인"·"고침"): 창구 메일함의 문구(칸, 지금 문구, 새 문구)로 "정정 SQL"의 미리 보기를 실행한다. `matches`가 `1`이고 `new_present`가 `false`일 때만 새 `row_version`으로 "정정 SQL"을 실행하고, `UPDATE 1`이면 "고침"으로 둔다. 그 밖(`UPDATE 0` 포함)은 실행하지 않고 사람이 글과 문구를 대조한다. 새 문구가 이미 그 자리에 있으면 "고침"으로 두고, 아니면 NSU-129 담당과 정한다.
4. 3번에서 다시 본 모든 건은(결과가 그대로인 건도) 창구 메일함에서 작성자 알림과 처리 결과 회신을 보냈는지 본다. 기록한 뒤 알리기 전에 장애가 났을 수 있기 때문이다. 보내지 않았으면 처리 순서 6~7번을 한다. 보냈으면 다시 알리지 않는다.
5. 모든 건이 "지움"·"고침"·"지우지 않음"·"이미 지운 글" 가운데 하나가 된 뒤에 게시판을 다시 연다.
6. 복원 기준점 뒤에 작성자가 앱에서 한 수정·삭제는 기록이 없어 돌아오지 않는다(ADR 02 "받아들인 위험").
