# 외부 계정 연결 삭제 (신고 처리)

신고를 받으면 운영자가 연결 행을 직접 지운다. 신고 API와 관리자 화면은 만들지 않는다(ADR [external_links/00](../adr/external_links/00_external_account_links.md) 2번). 관리자 기능은 곡 신고(NSU-104)를 만들 때 함께 만든다.

우리 서버는 영상·음원 파일을 보관하지 않고 링크와 플랫폼 ID만 가진다. 그래서 이 runbook은 주로 두 경우에 쓴다.

- Spotify 사칭: 남의 아티스트 페이지를 자기 것처럼 연결함
- 권리 침해 신고: 신고된 계정·영상으로 가는 링크를 우리가 계속 보여 주면 안 됨

YouTube 영상 자체가 문제인 신고는 YouTube에 신고하도록 안내한다. 우리 링크를 지우는 일과 별개다.

## 접속과 값 넣기

이 문서의 SQL은 모두 시연 서버에서 `psql.sh`로 접속해 실행한다([runbook demo_aws_setup](./demo_aws_setup.md) 7-2). 운영자 PC 등 다른 `psql`로 실행하지 않는다. 일회성 컨테이너라 접속을 끝내면 `psql` 명령 기록도 컨테이너와 함께 지워진다.

| 절 | 접속 |
|---|---|
| 대상 찾기, 삭제 뒤 확인, 공연 영상 링크 찾기, 공연 영상 링크 신고 처리 ID 만들기, 공연 영상 링크 신고 처리 기록 찾기, 공연 영상 링크 문의 처리 | 읽기 전용: `sudo /opt/nsu-demo/bin/psql.sh` |
| 삭제 SQL, 공연 영상 링크 신고 처리 SQL, 공연 영상 링크 기록 만료 정리(앱 롤백 중) | 쓰기: `sudo /opt/nsu-demo/bin/psql.sh --write` |

- 조회는 기본 접속으로 한다. 기본 접속은 읽기 전용 트랜잭션(`default_transaction_read_only`)이라 조회 SQL이 실수로 데이터를 바꾸지 못한다.
- 쓰기 절은 `--write`로 따로 접속해 실행한다. 조회하던 기본 접속에서 이어 실행하면 첫 잠금·쓰기 문장이 읽기 전용 트랜잭션 오류(`25006`)로 실패한다. 그때는 아무것도 바뀌지 않았다. 그 접속은 Ctrl-D로 끝내고 `--write`로 새로 접속해 그 절을 처음부터 실행한다.
- 신고자·문의자가 보낸 값(채널·아티스트·영상 ID, 사칭 대상 아티스트 ID, 가입 이메일)과 조회 결과에서 옮겨 적는 값(연결 ID, 아티스트 ID, 신고 처리 ID), 운영자가 고르는 코드(플랫폼, 사유 코드)는 모두 `\prompt`로 받는다. `\set` 줄에 값을 적지 않는다. `\set` 줄은 psql 슬래시 명령이라, 값에 작은따옴표나 역슬래시가 섞이면 따옴표가 닫히고 뒤가 새 명령(셸 실행 `\!` 포함)이 된다. `\prompt`는 입력을 해석하지 않고 변수에 그대로 담는다. `\set`은 `ON_ERROR_STOP`과 아래 `input_ok` 등 판정 변수의 초기화에만 쓴다.
- 값을 받는 블록은 `\prompt` 앞에서 그 블록이 받을 변수를 하나씩 `\unset`으로 지운다(`\unset`은 한 줄에 변수 하나만 받는다). `\prompt`를 취소하거나 값을 읽지 못하면 변수는 바뀌지 않아, 지우지 않으면 같은 접속에서 앞 신고의 값(빈 사칭 대상 포함)으로 이번 블록이 실행된다. 지운 변수는 `\bind`에 `:이름` 글자 그대로 넘어가 형식 확인에서 거짓이 되므로, 이번 블록에서 값을 모두 넣었을 때만 실행된다.
- 신고 메일·문의 메일에서 복사한 값은 터미널에 붙이기 전에 한 줄인지 확인한다. `\prompt`는 첫 줄만 값으로 읽고, 남은 줄은 psql 명령으로 실행된다(셸 실행 `\!` 포함). 형식 확인은 첫 줄만 보므로 이것을 막지 못한다. 값을 복사한 뒤 서버에 접속하지 않은 로컬 터미널(macOS)에서 `pbpaste | LC_ALL=C tr -d '\040-\176\200-\377' | wc -c`를 실행해 `0`일 때만 붙여 넣는다. 이 명령은 보이는 ASCII 글자와 UTF-8 글자(한글 이메일 등)를 지우고 남은 바이트를 센다. `0`이 아니면 개행·탭·제어 문자가 섞인 것이다. 값을 텍스트 편집기에 한 줄로 다시 옮겨 적은 뒤 확인을 다시 한다.
- `\prompt` 줄은 하나씩 입력하고, 안내가 나오면 값 한 줄을 그대로 붙여 넣는다. 값을 모두 받은 뒤 나머지 SQL을 붙여 넣는다. 블록을 한 번에 붙여 넣으면 다음 줄이 값으로 들어간다. 빈 값으로 넘기는 칸은 없다. 사칭 대상을 정하지 않는 신고는 `ALL`을 넣는다.
- 값은 `\bind … \g`(형식 확인은 `\bind … \gset`)로만 SQL에 넘긴다. `:'이름'` 같은 변수 치환은 쓰지 않는다. 치환하면 값이 SQL 문장에 붙어, 잠금 대기 초과 같은 오류가 날 때 PostgreSQL이 실패한 문장을 값과 함께 서버 로그에 남긴다(`log_min_error_statement` 기본값 `error`). `\bind`로 넘긴 값은 남지 않는다(`log_parameter_max_length_on_error` 기본값 0, [ADR external_links/01](../adr/external_links/01_performance_video_links.md) 13번). `\bind` 줄을 지우거나 그 앞 문장 끝에 `;`를 붙이지 않는다. `;`가 있으면 값 없이 먼저 실행돼 실패한다.
- 값을 받는 블록은 먼저 형식을 확인한다. `\set input_ok false`로 지난 결과를 지운 뒤, 첫 문장이 받은 값의 모양(ID의 글자와 길이, UUID 모양, 정해진 코드)을 보고 `input_ok`에 담고, `\if :input_ok`가 참일 때만 조회나 삭제를 실행한다. 초기화를 빼지 않는다. 형식 확인 문장이 취소되거나 실패하면 `\gset`은 변수를 바꾸지 않아, 같은 접속에서 앞 블록이 남긴 참으로 이번 값이 확인 없이 실행된다. 거짓이면 "입력 형식이 맞지 않다"만 출력하고 아무것도 실행하지 않는다. 그때는 신고자에게 값을 다시 받거나 조회 결과에서 다시 옮겨 적는다. 신고 처리 SQL이 기록을 확인하는 `record_exists`·`same_record`도 같은 이유로 `\gset` 앞에서 거짓으로 초기화한다. 형식이 틀린 값을 `::uuid` 변환이나 DB 제약이 거절하게 두지 않는 것은, 그 오류 문구에 값이 실려 서버 로그에 남기 때문이다.
- 절 하나는 새 접속 하나에서 실행하고, 절이 끝나면 `\q`로 접속을 닫는다. 신고 한 건, 확인 한 번, 조회 한 번마다 새로 접속한다. 앞 절의 변수, 열린 트랜잭션, 끝나지 않은 `\if`가 다음 절에 남지 않게 하기 위해서다.
- 절 중간에 실패하거나 취소(Ctrl-C)했거나, 붙여 넣기가 중간에 끊겼거나, 프롬프트가 평소 모양(`=>` 또는 `=#`로 끝남)이 아니면 그 접속에 더 입력하지 않는다. Ctrl-D로 접속을 끝내고 새 접속에서 그 절을 처음부터 실행한다. 이때는 `\q`를 쓰지 않는다. 건너뛰는 `\if` 안에서는 `\q`도 무시된다. 접속이 끝나면 열린 트랜잭션은 되돌려진다. 아래 표가 경우별 결과다.

| 경우 | 결과 | 할 일 |
|---|---|---|
| `\prompt`에서 취소, 값을 넣지 않음 | 그 변수는 블록 앞 `\unset`으로 비어 있어 `\bind`가 `:이름` 글자를 넘기고, 형식 확인이 거짓이다. 아무것도 실행하지 않는다 | Ctrl-D, 새 접속에서 처음부터 |
| 형식 확인 문장에서 취소·실패 | `input_ok`가 앞에서 거짓으로 초기화돼 `\if`가 실행하지 않는다 | 같다 |
| `BEGIN` 뒤 문장에서 취소·실패(잠금 대기 초과 포함) | 트랜잭션이 실패 상태가 되고 뒤 문장과 `COMMIT`은 아무것도 바꾸지 못한다. 프롬프트에 `!`가 보인다 | 같다. 접속을 끝내면 되돌려진다 |
| `\if` 안에서 끊김(`\endif` 전) | 프롬프트에 `@`나 `*`가 보이고, 뒤 입력이 건너뛰어지거나 열린 트랜잭션에 이어진다 | 같다 |
| 공연 영상 링크 신고 처리 SQL의 `COMMIT` 중에 끊겨 반영 여부를 모름, 또는 결과를 놓침 | 같은 신고 처리 ID로 다시 실행해도 된다. 그 ID의 기록이 있으면 새 기록을 만들지 않고 첫 기록 시각으로 지우므로, 첫 처리 뒤 아티스트가 다시 넣은 링크는 남는다. 알림 대상도 다시 나온다. 앞선 실행이 서버에 아직 열려 있으면 5초 뒤 잠금 대기로 실패하고, 그 실행은 1분 안에 커밋되거나 되돌려진다 | 2분 뒤 새 쓰기 접속에서 접수 기록의 같은 ID와 같은 값으로 다시 실행 |
| 같은 신고를 두 번 처리하려 함 | 같은 ID면 위와 같다. 새 ID를 만들면 새 기록 시각이 잡혀 첫 처리 뒤 다시 넣은 링크까지 지운다 | 신고 한 건에는 접수 때 만든 신고 처리 ID 하나만 쓴다 |
| 신고 처리 ID를 다른 신고의 값과 함께 넣음 | 그 ID의 기록과 값이 달라 되돌리고 아무것도 바꾸지 않는다 | 접수 기록의 ID와 값을 확인하고 다시 실행 |
| 외부 계정 "삭제 SQL"의 `COMMIT` 중에 끊김, 또는 결과를 놓침 | 연결 ID로만 지워 같은 연결 ID로 다시 실행해도 된다. 이미 지웠으면 `INSERT 0 0`이다. 아티스트가 다시 연결했으면 새 연결 ID라 지워지지 않는다 | 읽기 전용 새 접속에서 접수 기록의 연결 ID로 "삭제 뒤 확인"을 한다. 운영자 삭제 줄이 없을 때만 같은 연결 ID로 다시 실행 |
| 읽기 전용 접속에서 쓰기 절 실행 | 첫 잠금·쓰기 문장이 `25006`으로 실패하고 아무것도 바뀌지 않는다 | Ctrl-D, `--write`로 새 접속 |
| 값 앞뒤 공백, 대소문자 틀림, 빈 값 | 형식 확인이 거짓이다(이메일만 앞뒤 공백을 지운다). 빈 값으로 넓은 대상을 고르는 입력은 없다. 영상 전체가 대상이면 `ALL`을 직접 넣는다 | 값을 다시 옮겨 적는다 |
| 붙여 넣은 값에 개행·제어 문자 | 첫 줄만 값이 되고 남은 줄이 명령으로 실행될 수 있다. 형식 확인으로 막지 못한다 | 붙이기 전에 위 한 줄 확인을 한다 |

## 접수 창구

- 팀 메일 주소 `404notfound.kdy@gmail.com` 하나로 받는다(2026-11-18 사용자 지정). 서비스 화면 하단과 이용약관에 적는다.
- 화면 하단과 이용약관 표기는 공개 전에 한다(ADR 14번 공개 조건 5).
- 접수하면 바로 접수 시각을 기록한다(메일 수신 시각). 24시간은 이 시각부터 센다.

## 처리 기한

**접수 뒤 24시간 안에 해당 연결을 지운다.**

링크를 침해 게시물인 줄 알면서 계속 제공하면 공중송신권 침해의 방조가 될 수 있다(대법원 2021. 9. 9. 선고 2017도19025 전원합의체 판결). 그래서 "알게 된 뒤 곧바로 내린다"를 기한으로 정했다. 신고가 맞는지 따져 보는 일은 지운 뒤에 한다. 잘못 지웠으면 아티스트가 다시 연결하면 된다.

## 처리 순서

1. 접수 시각, 신고자가 알려 준 링크, 신고 종류를 기록한다.
2. 신고된 링크의 종류로 갈 곳을 고른다.
   - YouTube 채널·Spotify 아티스트 링크: 아래 "대상 찾기"로 지울 연결(`id`, `artist_id`, `provider`)을 찾는다. 찾지 못하면 이미 해제된 것이다. 신고자에게 그렇게 회신하고 끝낸다.
   - YouTube 영상 링크: 두 절을 모두 처리한다. 같은 영상이 두 표에 함께 있을 수 있다.
     - "대상 찾기"의 "영상 링크" 조회로 외부 계정 연결을 찾는다. 줄이 나오면 3~6단계로 지운다. 지울 줄은 "영상 링크" 절의 신고 종류별 기준으로 고른다(사칭 대상을 특정했으면 그 아티스트의 줄만).
     - 조회 결과와 상관없이 아래 "공연 영상 링크" 절의 "공연 영상 링크 신고 처리 ID 만들기"로 만든 ID를 접수 기록에 적고 "공연 영상 링크 신고 처리 SQL"을 실행한다. 사고로 행이 사라진 동안에는 공연 영상 링크 조회가 0줄이어도 신고 처리 기록이 남아야 문의 처리와 후속 표 복원 절차가 그 영상을 신고로 지운 것으로 가려낸다.
     - 두 절을 모두 마친 뒤에만 회신한다. 조회가 0줄이라고 신고 처리 SQL 없이 끝내지 않는다.
   - Vimeo 영상 링크: 외부 계정 연결에는 Vimeo가 없다. 바로 아래 "공연 영상 링크" 절로 간다.
   - 공연 영상 링크 표를 지울 때는 3~6단계 대신 그 절의 절차를 따른다. 1·7단계(접수 기록과 회신)는 같다.
3. 신고 종류에 맞는 사유 코드를 고른다.

| 신고 | 사유 코드(`reason`) |
|---|---|
| 권리 침해 | `TAKEDOWN_RIGHTS` |
| 사칭 | `TAKEDOWN_IMPERSONATION` |

4. 지울 연결 ID(`id`)와 `artist_id`를 접수 기록에 적고 "삭제 SQL"을 실행한다.
5. 그 연결 ID로 "삭제 뒤 확인"을 한다.
6. 아티스트에게 알린다("아티스트 알림 문구").
7. 신고자에게 처리했다고 회신하고, 기록에 처리 시각을 적는다.

## 대상 찾기

읽기만 하는 조회다. 신고자가 알려 준 링크에서 ID를 뽑아 연결을 찾는다. 링크 종류에 따라 다음 중 하나를 쓴다.

| 신고된 링크 | 뽑는 ID | 길이 |
|---|---|---|
| YouTube 채널 `https://www.youtube.com/channel/<채널 ID>` | 채널 ID | 24자 |
| Spotify 아티스트 `https://open.spotify.com/artist/<아티스트 ID>` | 아티스트 ID | 22자 |
| YouTube 영상 `https://www.youtube.com/watch?v=<영상 ID>`(다른 모양의 주소는 "공연 영상 링크 찾기"의 규칙으로 뽑는다) | 영상 ID | 11자 |

신고자가 준 링크는 믿을 수 없는 입력이다. ID 자리에 따옴표나 세미콜론이 든 링크를 보내 SQL을 끼워 넣을 수 있다. 그래서 위 "접속과 값 넣기"대로 값을 `\prompt`로 받아 `\bind`로 넘기고, ID가 영문자·숫자·`-`·`_`만으로 위 표의 길이(YouTube 채널 24자, Spotify 아티스트 22자, YouTube 영상 11자)인지(`input_ok`) 확인한 뒤에만 조회한다. 읽기 전용 접속에서 한다.

### 채널·아티스트 링크

```sql
\unset provider
\unset platform_id
\prompt '플랫폼(YOUTUBE 또는 SPOTIFY): ' provider
\prompt '채널·아티스트 ID: ' platform_id

\set input_ok false
SELECT ($1::text = 'YOUTUBE' AND $2::text ~ '^[A-Za-z0-9_-]{24}$')
    OR ($1::text = 'SPOTIFY' AND $2::text ~ '^[A-Za-z0-9_-]{22}$') AS input_ok
\bind :provider :platform_id \gset
\if :input_ok
SELECT id, artist_id, provider, connected_at
FROM external_accounts
WHERE provider = $1::text
  AND provider_account_id = $2::text
\bind :provider :platform_id \g
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

Spotify는 여러 아티스트가 같은 아티스트 페이지를 걸 수 있어 여러 줄이 나올 수 있다. 신고가 가리키는 아티스트(사칭한 쪽)만 골라 그 줄의 `id`와 `artist_id`를 정한다. 누구인지 알 수 없으면 신고자에게 되묻되, 24시간을 넘기지 않도록 모두 지우는 쪽을 먼저 고려한다.

### 영상 링크

영상은 연결 안에 고른 영상(`external_account_works`)으로만 들어 있다. 영상 ID로 그 영상을 고른 YouTube 연결을 찾는다.

```sql
\unset video_id
\prompt '영상 ID: ' video_id

\set input_ok false
SELECT $1::text ~ '^[A-Za-z0-9_-]{11}$' AS input_ok
\bind :video_id \gset
\if :input_ok
SELECT a.id, a.artist_id, a.provider, a.connected_at
FROM external_account_works w
JOIN external_accounts a ON a.id = w.external_account_id
WHERE w.provider_work_id = $1::text
\bind :video_id \g
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

- 같은 영상을 여러 아티스트가 고를 수 있어 여러 줄이 나올 수 있다. 지울 줄은 신고 종류로 정하고, 고른 줄마다 아래 "삭제 SQL"을 실행한다. 기준은 "공연 영상 링크 찾기"와 같다.
  - 권리 침해 신고: 모든 줄을 지운다.
  - 사칭 신고에서 대상 아티스트를 특정했으면: `artist_id`가 그 아티스트인 줄만 지운다. 함께 공연한 아티스트가 자기 연결에서 같은 영상을 정당하게 골랐을 수 있다. 그 아티스트의 줄이 없으면 이 표에서 지울 것은 없다.
  - 사칭 신고인데 접수 뒤 24시간 안에 대상을 특정하지 못했으면: 모든 줄을 지우고 지운 연결의 아티스트마다 알린다(Spotify 사칭과 같은 기준).
- 영상 하나만 지우는 절차는 두지 않는다. 감사 기록이 연결 단위이고, 신고된 영상을 고른 연결은 확인하는 동안 내리는 것이 이 runbook의 기준이다(ADR 2번). 아티스트는 영상을 다시 골라 연결할 수 있다.
- 조회 결과가 없으면 그 영상을 고른 연결이 이미 없는 것이다. 이 표에서 지울 것은 없다. 여기서 회신하지 않는다. YouTube 영상 신고는 결과와 상관없이 "공연 영상 링크 신고 처리 SQL"을 실행한 뒤 회신한다(처리 순서 2단계).

## 삭제 SQL

한 트랜잭션에서 계정 행(`users`, `FOR SHARE`)과 아티스트 잠금을 이 순서로 먼저 잡고, 연결 행을 지우고, 운영자 감사 기록을 남긴다. 고른 영상(`external_account_works`)은 계정을 지울 때 함께 지워진다.

- 잠금 키는 앱의 연결·고르기·해제와 같다(ADR 8번). 잠금을 잡지 않으면 같은 순간의 본인 요청과 엇갈릴 수 있다.
- 잠금을 5초 안에 얻지 못하면 실패한다. 실패하면 그 접속은 Ctrl-D로 끝내고 새 접속에서 이 절을 처음부터 다시 실행한다("접속과 값 넣기").
- 감사 기록의 `id`는 앱이 UUIDv7로 만들지만, 여기서는 `gen_random_uuid()`를 쓴다. 순서는 `occurred_at`으로 보므로 문제없다.
- 감사 기록에는 플랫폼 계정 ID를 남기지 않는다(ADR 7번). YouTube가 삭제를 요구하면 채널 ID도 지워야 하기 때문이다.

쓰기 접속(`psql.sh --write`)에서 실행한다. `\prompt` 네 줄로 값을 받는다. `account_id`와 `artist_id`는 "대상 찾기" 결과 줄의 `id`와 `artist_id`다. 지울 행은 연결 ID(`account_id`)로 정한다. 아티스트와 플랫폼만으로 지우면, 조회한 뒤 아티스트가 연결을 바꿨을 때 신고와 무관한 새 연결을 지운다.

```sql
\set ON_ERROR_STOP on
\unset account_id
\unset artist_id
\unset provider
\unset reason
\prompt '연결 ID(account_id): ' account_id
\prompt '아티스트 ID(artist_id): ' artist_id
\prompt '플랫폼(YOUTUBE 또는 SPOTIFY): ' provider
\prompt '사유 코드(TAKEDOWN_RIGHTS 또는 TAKEDOWN_IMPERSONATION): ' reason

\set input_ok false
SELECT $1::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
   AND $2::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
   AND $3::text IN ('YOUTUBE', 'SPOTIFY')
   AND $4::text IN ('TAKEDOWN_RIGHTS', 'TAKEDOWN_IMPERSONATION') AS input_ok
\bind :account_id :artist_id :provider :reason \gset
\if :input_ok
BEGIN;
SET LOCAL lock_timeout = '5s';
-- 계정 행을 먼저 잠근다. 회원 탈퇴와 같은 순서라 겹쳐도 교착하지 않는다
SELECT 1 FROM users WHERE id = $1::uuid FOR SHARE
\bind :artist_id \g
SELECT pg_advisory_xact_lock(hashtextextended('extacct:' || $1::uuid::text, 0))
\bind :artist_id \g

WITH deleted AS (
    DELETE FROM external_accounts
    WHERE id = $1::uuid
      AND artist_id = $2::uuid
      AND provider = $3::text
    RETURNING id, artist_id, provider
)
INSERT INTO external_account_audit_events
    (id, artist_id, external_account_id, provider, event_type, actor, reason, occurred_at)
SELECT gen_random_uuid(), artist_id, id, provider, 'DISCONNECTED', 'OPERATOR', $4::text, now()
FROM deleted
\bind :account_id :artist_id :provider :reason \g
COMMIT;
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

- 마지막 줄 앞에 `INSERT 0 1`이 보이면 연결 1개를 지우고 기록을 남긴 것이다. `INSERT 0 0`이면 그 연결 ID의 행이 없었던 것이고, 아무것도 바뀌지 않았다. 앞선 실행이 이미 지웠거나(결과를 놓친 뒤 다시 실행), 조회한 뒤 아티스트가 연결을 해제한 경우다. 같은 연결 ID로 "삭제 뒤 확인"을 해서 가린다. "대상 찾기"부터 다시 하지 않는다. 다시 찾으면 그 사이 아티스트가 다시 연결한 새 연결이 나와, 신고와 무관한 연결을 지우게 된다.
- 사유 코드가 `TAKEDOWN_RIGHTS`, `TAKEDOWN_IMPERSONATION`이 아니면 형식 확인에서 멈춘다(DB 제약도 거절한다). 이때는 연결도 기록도 바뀌지 않는다.

## 삭제 뒤 확인

읽기 전용 접속에서 한다. `account_id`와 `artist_id`는 접수 기록에 적은 값("삭제 SQL"에 넣은 값)이다. 그 연결 ID 한 건의 감사 기록만 본다. 아티스트의 최근 기록으로 보지 않는다. 같은 사유로 다른 연결을 지운 기록을 이번 결과로 잘못 보거나, 이번 기록이 다른 기록에 밀려 보이지 않을 수 있기 때문이다.

```sql
\unset account_id
\unset artist_id
\prompt '연결 ID(account_id): ' account_id
\prompt '아티스트 ID(artist_id): ' artist_id

\set input_ok false
SELECT $1::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
   AND $2::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' AS input_ok
\bind :account_id :artist_id \gset
\if :input_ok
SELECT provider, event_type, actor, reason, occurred_at
FROM external_account_audit_events
WHERE artist_id = $2::uuid
  AND external_account_id = $1::uuid
ORDER BY occurred_at
\bind :account_id :artist_id \g
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

- `DISCONNECTED`·`OPERATOR` 줄이 있으면 그 연결은 운영자 삭제로 지워졌다. 이번 실행이 지웠든, 결과를 놓친 앞선 실행이 지웠든 같다. 사유 코드가 이번 신고와 같은지 보고 끝낸다.
- `DISCONNECTED` 줄의 `actor`가 `ARTIST`나 `SYSTEM`이면 운영자가 지우기 전에 아티스트가 해제했거나 확인 작업이 지웠다. 연결은 이미 없다. 신고자에게 이미 해제됐다고 회신한다.
- `CONNECTED` 줄만 있으면 삭제가 반영되지 않았다. 새 쓰기 접속에서 같은 연결 ID로 "삭제 SQL"을 다시 실행한다.
- 줄이 없으면 연결 ID나 아티스트 ID를 잘못 옮겼거나, 아티스트가 탈퇴해 기록이 지워졌다. 접수 기록에 적은 "대상 찾기" 결과와 값을 다시 대조한다. "대상 찾기"를 새로 돌려 나온 다른 연결 ID로 바꾸지 않는다.
- 그 아티스트의 Trust Profile은 다음 조회부터 `EXTERNAL_ACCOUNT`를 보여 주지 않는다. 연결 목록 조회에서도 빠진다. 확인 정보를 DB에서 직접 읽기 때문에 따로 할 일은 없다.
- 표시 정보 캐시는 그 연결 ID로만 찾으므로 연결이 없으면 읽히지 않는다. 지우고 싶으면 Redis에서 다음 키를 지운다. 두고 있어도 1시간 안에 스스로 사라진다.

```text
DEL extacct:display:<연결 ID> extacct:display-failed:<연결 ID> extacct:candidates:<연결 ID>
```

연결 ID는 "삭제 SQL" 실행 전 "대상 찾기" 결과의 `id`다.

## 아티스트 알림 문구

신고한 사람의 정보는 알리지 않는다. 알림 수단(메일, 서비스 안 알림)은 정해지지 않아 운영자가 가입 이메일로 보낸다.

> 제목: [CLAP SOUND] {YouTube 채널 | Spotify 아티스트 페이지} 연결을 해제했어요
>
> 안녕하세요, {이름}님.
>
> {권리 침해 | 사칭} 신고가 접수되어, 확인하는 동안 서비스에서 {YouTube | Spotify} 연결을 해제했어요. 고르셨던 영상 목록도 함께 지워졌어요. 계정과 다른 정보는 그대로예요.
>
> 본인의 계정이 맞는데 잘못 해제됐다고 생각하시면 404notfound.kdy@gmail.com으로 알려 주세요. 확인한 뒤 다시 연결하실 수 있어요. 같은 내용의 신고가 다시 들어오면 다시 해제될 수 있어요.

## 같은 링크를 다시 걸 때

지운 링크를 다시 거는 것을 막는 차단 기록은 두지 않는다(ADR 2번, 사용자 결정). 다시 걸면 이 절차로 다시 지운다. 반복되면 계정 조치(곡 신고의 반복 침해 조치, NSU-104)로 다룬다.

## 공연 영상 링크

공연 영상 링크는 아티스트가 마이페이지 "공연 영상"에 직접 넣은 YouTube·Vimeo 영상 주소다([17 공연 영상 링크 API](../api/17_performance_video_links.md)). 외부 계정 연결과 다른 표(`performance_video_links`)에 있다. 우리는 영상 파일을 갖지 않고 플랫폼과 영상 ID, 아티스트가 쓴 제목만 가진다.

- 접수 창구, 처리 기한(24시간), 처리 순서 1·7(접수 기록과 회신)은 위와 같다.
- 사유 코드와 운영자 감사 기록은 없다([ADR external_links/01](../adr/external_links/01_performance_video_links.md) 11번). 신고 종류, 신고 처리 기록 ID, 지운 행의 `id`, 처리 시각은 접수 기록에 적는다. 지우기는 아래 "공연 영상 링크 신고 처리 SQL" 하나로 한다. 이 SQL은 지울 대상을 DB에 35일 기록하고, 같은 트랜잭션에서 그 기록의 조건으로 링크를 지운다. 문의 처리와 후속 표 복원 절차가 신고로 지운 영상을 가려내게 하기 위해서다.
- 영상 자체가 문제인 신고는 YouTube·Vimeo에 신고하도록 안내한다. 우리 링크를 지우는 일과 별개다.
- 사칭 신고는 접수할 때 신고자에게 사칭한 아티스트의 프로필 주소를 함께 받는다. 대상을 모르는 경우를 줄이기 위해서다.
- 아티스트가 링크가 사라졌다고 문의하면 아래 "공연 영상 링크 문의 처리"로 한다. 잘못 지운 링크는 한꺼번에 되살리지 않는다.

### 공연 영상 링크 찾기

읽기만 하는 조회다. 신고된 링크에서 플랫폼과 영상 ID를 API와 같은 규칙([17 §2.1 주소 해석](../api/17_performance_video_links.md#21-주소-해석))으로 뽑는다. API가 저장한 영상은 그 영상을 넣을 때 쓴 원래 주소로 신고가 와도 이 규칙으로 찾을 수 있다.

0. 영상 ID를 뽑기 전에 주소 전체를 확인한다(17 §2.1의 1·2와 같다). 앞뒤 공백을 지운 뒤 2,048자 이하이고, scheme이 `http`·`https`(대소문자 무시)이고, 주소 안에 공백·탭·줄바꿈·역슬래시가 없고, 주소의 모든 `%` 뒤가 16진수 두 글자여야 한다. 하나라도 어긋나면 API가 받지 않는 주소다(아래 6). 쿼리의 다른 쌍만 깨졌어도 같다. API는 주소 전체를 URI로 먼저 읽어 거절한다(PR #420 Codex 지적).
1. 호스트를 소문자로 읽고, 맨 앞의 `www.`나 `m.` 하나를 뗀다.
2. 경로를 `/`로 나누고 빈 조각을 뺀다. 경로 조각의 퍼센트 인코딩은 풀지 않는다.
3. 아래 표에서 호스트의 줄을 찾아 영상 ID를 고른다. 쿼리는 `&`로 나눠 앞에서부터 본다. 쌍마다 `=` 앞의 이름도 퍼센트 인코딩을 푼 뒤 비교하고, 이름이 맞는 첫 쌍의 값을 쓴다. 예: `?%76=<영상 ID>`의 `%76`은 `v`다.
| 호스트(1 뒤) | `platform` | 영상 ID | 예 |
|---|---|---|---|
| `youtu.be` | `YOUTUBE` | 첫 조각 | `https://youtu.be/<영상 ID>?si=…` |
| `youtube.com`, `youtube-nocookie.com` | `YOUTUBE` | 첫 조각이 `shorts`·`embed`·`live`면 둘째 조각, 아니면 쿼리 `v`(경로가 없어도 같다) | `https://www.youtube.com/watch?v=<영상 ID>&t=30`, `https://youtube.com/?v=<영상 ID>`, `https://m.youtube.com/shorts/<영상 ID>` |
| `vimeo.com` | `VIMEO` | 첫 조각 | `https://vimeo.com/<영상 ID>`, `https://vimeo.com/<영상 ID>/<해시>` |
| `player.vimeo.com`(첫 조각이 `video`) | `VIMEO` | 둘째 조각 | `https://player.vimeo.com/video/<영상 ID>?h=<해시>` |

4. 쿼리 `v` 값에 `%`가 있으면 퍼센트 인코딩을 푼다. `%`와 뒤의 16진수 두 글자가 한 글자다(대소문자 무시). 영상 ID에 들 수 있는 글자는 `%30`~`%39` → `0`~`9`, `%41`~`%5A` → `A`~`Z`, `%61`~`%7A` → `a`~`z`, `%2D` → `-`, `%5F` → `_`이다. 예: `v=dQw4w9WgXc%51`은 `dQw4w9WgXcQ`다. 이 밖의 코드가 나오면 API가 받지 않는 주소다.
5. 푼 영상 ID가 YouTube는 영문자·숫자·`-`·`_` 11자, Vimeo는 숫자 6~12자인지 본다.
6. 표에 없는 호스트, 경로의 점 조각(`.`, `..`, `%2e` 등), 5의 모양이 아닌 ID는 API가 받지 않는 주소다(17 §2.1). 그런 주소로 저장된 링크는 없다. 그 주소는 브라우저로 열지 않는다(신고자가 정한 외부 사이트에 운영자가 접속하게 된다). 신고자에게 영상 주소를 다시 받는다. 플랫폼과 영상 ID를 이미 알면 위 모양을 확인한 뒤 정규 주소(`https://www.youtube.com/watch?v=<영상 ID>`, `https://vimeo.com/<영상 ID>`)만 연다.

이 조회는 누가 그 영상을 넣었는지 보는 데 쓴다(사칭 대상 확인). 지우기는 이 조회 결과가 아니라 신고 처리 SQL이 기록의 조건으로 한다.

읽기 전용 접속에서 한다. 값은 "접속과 값 넣기"대로 `\prompt`로 받고, 플랫폼과 영상 ID가 5의 모양인지(`input_ok`) 확인한 뒤에만 조회한다. 거짓이면 신고자에게 링크를 다시 받는다. `platform`은 `YOUTUBE`나 `VIMEO` 중 하나를 입력한다.

```sql
\unset platform
\unset video_id
\prompt '플랫폼(YOUTUBE 또는 VIMEO): ' platform
\prompt '영상 ID: ' video_id

\set input_ok false
SELECT ($1::text = 'YOUTUBE' AND $2::text ~ '^[A-Za-z0-9_-]{11}$')
    OR ($1::text = 'VIMEO' AND $2::text ~ '^[0-9]{6,12}$') AS input_ok
\bind :platform :video_id \gset
\if :input_ok
SELECT id, artist_id, platform, video_id, title, created_at
FROM performance_video_links
WHERE platform = $1::text
  AND video_id = $2::text
\bind :platform :video_id \g
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

- 같은 영상을 여러 아티스트가 넣을 수 있어 여러 줄이 나올 수 있다. 함께 공연한 아티스트들이 같은 영상을 정당하게 넣을 수 있다.
- 권리 침해 신고(영상 자체가 문제)면 그 영상의 모든 줄이 대상이다. 신고 처리 SQL의 `target_artist_id`에 `ALL`을 넣는다.
- 사칭 신고(남의 공연 영상을 자기 것처럼 넣음)면 신고자에게 사칭한 아티스트의 프로필 주소를 받고, 그 주소의 아티스트 ID를 `target_artist_id`에 넣는다. 그 아티스트의 줄만 지워지고 다른 줄은 남는다.
- 사칭 신고인데 대상 아티스트를 특정하지 못하면 신고자에게 프로필 주소를 다시 요청하고, 접수 기록에 "대상 확인 대기"와 요청 시각을 적는다.
- 접수 뒤 24시간 안에 대상을 특정하지 못하면 `target_artist_id`에 `ALL`을 넣고 신고 처리 SQL을 실행한다. 그 영상의 줄이 모두 지워진다. 지운 줄의 아티스트마다 "공연 영상 링크 알림 문구"로 알린다(Spotify 절과 같은 기준, [ADR external_links/01](../adr/external_links/01_performance_video_links.md) 11번). 사칭하지 않은 아티스트는 마이페이지에서 바로 다시 추가할 수 있다. 접수 기록에 "대상 불명으로 모두 지움"을 적는다.
- 이 조회가 0줄이어도 신고 처리 SQL을 실행한다. 사고로 행이 사라진 동안이면 0줄이 나오고, 그때 기록이 있어야 후속 표 복원 절차가 그 링크를 되살리지 않는다. 0줄로 회신하고 끝내는 분기는 없다. 그래서 표 복원 뒤 신고를 다시 조회하는 단계도 없다.
- 이 조회는 표 전체를 읽는다. 아티스트당 10개라 표가 작다(ADR external_links/01 마이그레이션 스케치의 shortcut).

### 공연 영상 링크 신고 처리 ID 만들기

신고 처리 SQL을 처음 실행하기 전에 그 신고의 처리 ID(`takedown_id`)를 하나 만들어 접수 기록에 먼저 적는다. 읽기 전용 접속에서 한다.

```sql
SELECT gen_random_uuid() AS takedown_id;
```

- 신고 한 건에 ID 하나다. 그 신고는 끝까지(2분 뒤 다시 실행, 끊긴 뒤 다시 실행, 대상 재확인 뒤 실행) 이 ID 하나로 실행한다. 다른 신고의 ID를 쓰지 않는다.
- 신고 처리 SQL은 이 ID로 신고 처리 기록을 남긴다. 같은 ID의 기록이 이미 있으면 새로 남기지 않고 그 기록의 시각으로 지운다. 그래서 같은 ID로 몇 번 실행해도 지우는 기준(기록 시각)이 바뀌지 않는다. 결과를 놓쳤거나 `COMMIT` 중에 끊겨 반영 여부를 몰라도, 기록을 찾지 않고 같은 ID와 같은 값으로 다시 실행한다.
- ID를 접수 기록에 적기 전에는 신고 처리 SQL을 실행하지 않는다. 적지 않은 ID로 실행한 뒤 결과를 놓치면 같은 ID로 다시 실행할 수 없다.

### 공연 영상 링크 신고 처리 SQL

지울 대상이 정해지면(권리 침해, 사칭 대상 특정, 사칭 대상 불명 24시간) 이 SQL을 실행하고, 2분 뒤 새 접속에서 같은 네 값으로 한 번 더 실행한다. 한 트랜잭션에서 다음을 한다.

1. 대상 아티스트가 있으면 그 `users` 행을 잠그고 상태와 역할을 본다.
2. 신고 처리 ID로 신고 처리 기록(`performance_video_link_takedowns`)을 한 줄 남긴다. 같은 ID의 기록이 이미 있으면 남기지 않는다(`ON CONFLICT (id) DO NOTHING`). 대상 ID가 아티스트(`ARTIST`)가 아니거나, 없는 계정이거나, 이미 탈퇴했으면 남기지 않는다.
3. 그 ID의 기록이 이번 값(플랫폼, 영상 ID, 대상)과 같은지 본다. 기록이 없거나 값이 다르면 되돌리고(`ROLLBACK`) 아무것도 바꾸지 않는다.
4. 그 기록의 조건에 맞는 링크를 지운다. 조건은 플랫폼과 영상 ID가 같고, 대상 아티스트가 비었거나 같고, 기록 시각 이전에 추가된(`created_at <= recorded_at`) 행이다.
5. 이 신고로 지운 링크를 모두 보여 준다(알림 대상). 앞선 실행이 지운 것도 지운 링크 기록에서 다시 읽는다.
6. 마지막에 35일보다 오래된 신고 처리 기록을 지운다. 다른 트랜잭션이 잠근 기록은 건너뛴다.

기록과 삭제가 한 트랜잭션이라 기록만 남고 지우지 않은 틈이 없다. 이 표만 백업에서 되돌리는 후속 절차([ADR external_links/01](../adr/external_links/01_performance_video_links.md) 15번)도 같은 조건으로 행을 빼게 된다. 사고로 행이 사라진 동안 실행해 지운 줄이 0개여도 기록은 남는다.

- 쓰기 접속(`psql.sh --write`)에서 실행한다. "공연 영상 링크 찾기"를 한 읽기 전용 접속에서 이어 실행하지 않는다.
- `takedown_id`는 "신고 처리 ID 만들기"로 만들어 접수 기록에 적은 값이다. `platform`과 `video_id`는 "공연 영상 링크 찾기"와 같은 값이다. 모두 `\prompt`로 다시 받고, 첫 문장이 찾기와 같은 모양과 신고 처리 ID·대상 아티스트 ID의 UUID 모양을 확인한다(`input_ok`). 거짓이면 아무것도 실행하지 않는다.
- 네 값은 문장 끝의 `\bind … \g` 줄로 넘긴다("접속과 값 넣기"). psql이 값을 SQL 문장에 붙여 보내면, 잠금 대기 초과 같은 오류가 날 때 PostgreSQL이 실패한 문장을 영상 ID·회원 번호와 함께 서버 로그에 남긴다(`log_min_error_statement` 기본값 `error`). `\bind`로 넘긴 값은 로그에 남지 않는다(`log_parameter_max_length_on_error` 기본값 0, [ADR external_links/01](../adr/external_links/01_performance_video_links.md) 13번). `\bind` 줄을 지우거나 그 앞 문장 끝에 `;`를 붙이지 않는다. `;`가 있으면 값 없이 먼저 실행돼 실패한다.
- `target_artist_id`는 사칭 신고에서 특정한 아티스트 ID다. 권리 침해 신고와, 24시간 안에 사칭 대상을 특정하지 못한 경우에는 대문자 `ALL`을 직접 넣는다. `ALL`이면 그 영상의 모든 아티스트가 대상이다. 빈 값은 형식 확인에서 거절한다. 값이 비거나 앞 신고에서 남아도 영상 전체 삭제로 넓어지지 않게 하기 위해서다.
- `target_artist_id`도 신고자가 보낸 프로필 주소에서 온 믿을 수 없는 입력이다. 형식 확인은 `ALL`과 16진수 소문자·`-`로 된 36자(`8-4-4-4-12`)만 받는다. 거짓이면 신고자에게 프로필 주소를 다시 받는다.
- 기록 시각 이전에 추가된 링크만 대상이다. 신고 뒤 아티스트가 다시 넣은 링크는 지우지 않는다(ADR external_links/01 11번).
- 대상 아티스트의 `users` 행, 링크 표, 기록 표 순으로 잠근다. 앱 삭제·탈퇴와 같은 순서라 서로 기다리다 교착하지 않는다.
- 오래된 기록 정리는 링크를 지운 뒤 마지막에 한다. 앞에 두면 탈퇴와 서로 기다리다 교착할 수 있다(ADR external_links/01 15번).
- 기록 표에 쓴 트랜잭션은 시작한 지 1시간이 지나 커밋하면 DB가 커밋을 거절한다. 이 SQL은 한 번에 끝까지 실행하고, `BEGIN` 뒤에 멈춰 두지 않는다.
- 다른 작업이 링크 표나 기록을 잡고 있으면 5초 뒤 실패할 수 있다. 실패하면 아무것도 바뀌지 않았다. 그 접속은 Ctrl-D로 끝내고 새 접속에서 같은 네 값으로 이 절을 처음부터 다시 실행한다("접속과 값 넣기"). 같은 ID라 기준 시각은 바뀌지 않는다.
- 대상 아티스트가 탈퇴하면 DB가 그 아티스트의 기록을 지운다.
- 아티스트 잠금은 잡지 않는다. 지우기는 개수를 늘리지 않아 앱의 삭제도 잠금을 잡지 않는다.
- 같은 ID의 앞선 실행이 아직 서버에 열려 있으면(접속이 끊겼는데 서버가 아직 모름) 기록을 넣는 문장이 그 트랜잭션을 기다리다 5초 뒤 실패한다. 이 SQL은 트랜잭션 안에서 1분 넘게 입력이 없으면 서버가 접속을 끊게 한다(`idle_in_transaction_session_timeout`). 그래서 앞선 실행은 1분 안에 커밋되거나 되돌려진다. 2분 뒤 새 접속에서 같은 네 값으로 다시 실행한다.

```sql
\set ON_ERROR_STOP on
\unset takedown_id
\unset platform
\unset video_id
\unset target_artist_id
\prompt '신고 처리 ID(takedown_id): ' takedown_id
\prompt '플랫폼(YOUTUBE 또는 VIMEO): ' platform
\prompt '영상 ID: ' video_id
\prompt '사칭 대상 아티스트 ID(영상 전체면 ALL): ' target_artist_id

\set input_ok false
SELECT $1::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
   AND (($2::text = 'YOUTUBE' AND $3::text ~ '^[A-Za-z0-9_-]{11}$')
     OR ($2::text = 'VIMEO' AND $3::text ~ '^[0-9]{6,12}$'))
   AND ($4::text = 'ALL' OR $4::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$') AS input_ok
\bind :takedown_id :platform :video_id :target_artist_id \gset
\if :input_ok
BEGIN;
SET LOCAL lock_timeout = '5s';
SET LOCAL idle_in_transaction_session_timeout = '1min';
SELECT id, status, role FROM users
WHERE id = NULLIF($1::text, 'ALL')::uuid
FOR SHARE
\bind :target_artist_id \g
LOCK TABLE performance_video_links IN ROW EXCLUSIVE MODE;
INSERT INTO performance_video_link_takedowns (id, platform, video_id, artist_id, recorded_at)
SELECT $1::uuid, $2::text, $3::text, NULLIF($4::text, 'ALL')::uuid, now()
WHERE NULLIF($4::text, 'ALL') IS NULL
   OR EXISTS (
    SELECT 1 FROM users
    WHERE id = NULLIF($4::text, 'ALL')::uuid
      AND role = 'ARTIST' AND status <> 'WITHDRAWN')
ON CONFLICT (id) DO NOTHING
\bind :takedown_id :platform :video_id :target_artist_id \g
\set record_exists false
\set same_record false
SELECT EXISTS (
           SELECT 1 FROM performance_video_link_takedowns WHERE id = $1::uuid) AS record_exists,
       EXISTS (
           SELECT 1 FROM performance_video_link_takedowns
           WHERE id = $1::uuid
             AND platform = $2::text
             AND video_id = $3::text
             AND artist_id IS NOT DISTINCT FROM NULLIF($4::text, 'ALL')::uuid) AS same_record
\bind :takedown_id :platform :video_id :target_artist_id \gset
\if :same_record
WITH t AS (
    SELECT id, platform, video_id, artist_id, recorded_at
    FROM performance_video_link_takedowns
    WHERE id = $1::uuid
), d AS (
    DELETE FROM performance_video_links l
    USING t
    WHERE l.platform = t.platform
      AND l.video_id = t.video_id
      AND (t.artist_id IS NULL OR l.artist_id = t.artist_id)
      AND l.created_at <= t.recorded_at
    RETURNING l.id, l.artist_id, l.title
)
SELECT t.id AS takedown_id, t.recorded_at, d.id AS link_id, d.artist_id, d.title
FROM t LEFT JOIN d ON true
\bind :takedown_id \g
SELECT d.artist_id, d.id AS link_id, d.deleted_at
FROM performance_video_link_takedowns t
JOIN performance_video_link_deletions d
  ON d.platform = t.platform
 AND d.video_id = t.video_id
 AND (t.artist_id IS NULL OR d.artist_id = t.artist_id)
 AND d.deleted_at >= t.recorded_at
WHERE t.id = $1::uuid
ORDER BY d.artist_id, d.deleted_at
\bind :takedown_id \g
DELETE FROM performance_video_link_takedowns
WHERE id IN (
    SELECT id FROM performance_video_link_takedowns
    WHERE recorded_at < now() - interval '35 days'
    FOR UPDATE SKIP LOCKED);
COMMIT;
\else
ROLLBACK;
\if :record_exists
\echo 이 신고 처리 ID는 다른 플랫폼·영상·대상으로 이미 기록돼 있다. 아무것도 바꾸지 않았다.
\else
\echo 기록하지 않았다. 첫 결과(대상 계정)를 본다.
\endif
\endif
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

- 첫 결과(`id`, `status`, `role`)는 대상 계정이다. 대상 ID가 `ALL`이거나 없는 계정이면 줄이 없다.
- "기록하지 않았다"가 나오면 기록도 삭제도 하지 않았다. 첫 결과를 본다.
  - `role`이 `ARTIST`이고 `status`가 `WITHDRAWN`이면 대상 아티스트가 이미 탈퇴했다. 그 아티스트의 링크와 이 신고의 기록은 탈퇴 때 지워졌다(2분 뒤 다시 실행 전에 탈퇴한 경우도 같다). 접수 기록에 "대상 탈퇴"를 적고 회신한다.
  - 첫 결과에 줄이 없거나 `role`이 `ARTIST`가 아니면 사칭 대상을 잘못 특정했다. 처리 완료로 회신하지 않는다. 접수 기록에 "대상 재확인"을 적고, 신고자에게 사칭한 아티스트의 프로필 주소를 다시 받는다. 받은 뒤 같은 신고 처리 ID로 이 SQL을 다시 실행한다(기록이 없어 그 ID를 그대로 쓴다). 24시간 기준(위 "대상 확인 대기")은 처음 접수 시각부터 센다.
- "다른 플랫폼·영상·대상으로 이미 기록돼 있다"가 나오면 아무것도 바꾸지 않았다. 신고 처리 ID나 값을 잘못 옮긴 것이다. 접수 기록의 ID와 이 신고의 값을 다시 확인하고 바로잡아 다시 실행한다.
- 그 밖에는 결과가 두 개 나온다.
  - 처리 결과(`takedown_id`, `recorded_at`, `link_id`, `artist_id`, `title`): `recorded_at`을 접수 기록에 적는다. `link_id`가 있는 줄은 이번 실행에서 지운 링크다. `link_id`가 빈 한 줄만 나오면 이번 실행에서 지운 링크가 없다.
  - 알림 대상(`artist_id`, `link_id`, `deleted_at`): 이 신고로 지운 링크 전부다(앞선 실행 포함, 지운 링크 기록에서 읽는다). 아티스트마다 한 번 알린다("공연 영상 링크 알림 문구"). 앞선 실행의 결과를 놓쳤어도 여기서 다시 얻는다. 지운 링크 기록에는 제목이 없어, 처리 결과에 없는 줄은 제목 대신 정규 주소를 적는다.
  - 알림 대상의 `deleted_at`이 `recorded_at`과 같은 줄은 첫 실행이 지운 것이다. 늦은 줄은 다시 실행이 지운 것이거나, 신고 뒤 아티스트가 같은 영상을 다시 넣었다가 스스로 지운 것이다. 지운 링크 기록으로는 둘을 가르지 못한다. 그 아티스트가 신고된 영상을 넣었던 것은 같아서 알린다. 이미 알린 아티스트에게는 다시 보내지 않는다.
- 링크를 지웠든 안 지웠든 2분 뒤 새 쓰기 접속에서 같은 네 값으로 다시 실행한다. 신고 처리 SQL이 시작될 때 아직 커밋되지 않은 앱의 추가는 그 실행이 보지 못한다. DB가 추가 트랜잭션을 1분 안으로 묶으므로(`created_at`은 트랜잭션 시작 시각), 2분 뒤 실행이 남은 줄을 지운다. 기록 시각 뒤에 추가된 링크는 지우지 않는다.
  - 처리 결과가 `link_id` 빈 한 줄이면 끝났다. 알림 대상 모두에게 알렸는지 확인하고 신고자에게 회신한다.
  - `link_id`가 있으면 그 아티스트에게도 알리고, 2분 뒤 다시 실행해 빈 한 줄을 확인한다.
- 지운 행은 DB 트리거가 지운 링크 기록에도 남긴다.
- 목록 API는 DB를 바로 읽으므로 캐시를 지울 일은 없다. 그 아티스트의 프로필과 다른 공연 영상 링크는 그대로다.

### 공연 영상 링크 신고 처리 기록 찾기

영상 하나의 신고 처리 기록을 본다. "공연 영상 링크 문의 처리"에서 둘째 조회가 0줄일 때 쓴다. 읽기 전용 접속에서 한다. 신고 처리 SQL을 다시 실행할지는 이 결과로 정하지 않는다. 다시 실행은 접수 기록의 신고 처리 ID로 한다("신고 처리 ID 만들기").

```sql
\unset platform
\unset video_id
\prompt '플랫폼(YOUTUBE 또는 VIMEO): ' platform
\prompt '영상 ID: ' video_id

\set input_ok false
SELECT ($1::text = 'YOUTUBE' AND $2::text ~ '^[A-Za-z0-9_-]{11}$')
    OR ($1::text = 'VIMEO' AND $2::text ~ '^[0-9]{6,12}$') AS input_ok
\bind :platform :video_id \gset
\if :input_ok
SELECT id AS takedown_id, artist_id, recorded_at
FROM performance_video_link_takedowns
WHERE platform = $1::text
  AND video_id = $2::text
ORDER BY recorded_at
\bind :platform :video_id \g
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

- `artist_id`가 빈 줄은 영상 전체 신고(권리 침해, 사칭 대상 불명)다. 값이 있는 줄은 그 아티스트만 대상인 사칭 신고다.
- 기록은 35일 뒤 지워지고, 대상 아티스트가 탈퇴하면 그 아티스트의 기록도 지워진다. 그보다 오래된 신고는 접수 기록(메일함)에서 찾는다.

### 공연 영상 링크 알림 문구

신고한 사람의 정보는 알리지 않는다. 운영자가 가입 이메일로 보낸다.

> 제목: [CLAP SOUND] 공연 영상 링크를 지웠어요
>
> 안녕하세요, {이름}님.
>
> {권리 침해 | 사칭} 신고가 접수되어, 확인하는 동안 마이페이지 공연 영상에서 "{영상 제목}" 링크를 지웠어요. 다른 공연 영상과 계정 정보는 그대로예요.
>
> 본인의 영상이 맞는데 잘못 지워졌다고 생각하시면 404notfound.kdy@gmail.com으로 알려 주세요. 확인한 뒤 다시 등록하실 수 있어요. 같은 내용의 신고가 다시 들어오면 다시 지워질 수 있어요.

제목을 모르면(신고 처리 SQL의 알림 대상에는 있고 처리 결과에는 없는 줄) "{영상 제목}" 자리에 정규 주소(`https://www.youtube.com/watch?v=<영상 ID>`, `https://vimeo.com/<영상 ID>`)를 적는다.

사칭 신고의 대상을 특정하지 못해 그 영상의 줄을 모두 지웠으면, 알림 본문의 마지막 문단을 다음으로 바꾼다.

> 신고된 계정을 특정하지 못해, 같은 영상을 등록한 모든 아티스트의 링크를 지웠어요. 직접 공연하신 영상이면 마이페이지 공연 영상에서 바로 다시 등록하실 수 있어요. 궁금한 점은 404notfound.kdy@gmail.com으로 알려 주세요.

지운 링크를 다시 넣는 것은 막지 않는다. 다시 넣으면 이 절차로 다시 지운다("같은 링크를 다시 걸 때"와 같다).

### 공연 영상 링크 문의 처리

아티스트가 "공연 영상 링크가 사라졌다"고 문의할 때 쓴다. 잘못된 `DELETE`(운영자 실수 등)로 지운 링크는 한꺼번에 되살리지 않는다. 그 아티스트 본인의 문의가 오면 이 절차로 기록을 확인하고, 아티스트가 앱에서 다시 넣게 한다([ADR external_links/01](../adr/external_links/01_performance_video_links.md) 16번, 2026-12-13 사용자 결정).

- 운영자는 링크 표에 직접 넣지 않는다. 지운 링크 기록에는 제목과 Vimeo 해시가 없고, 앱의 추가가 주소 해석·제목 규칙·개수 상한·중복을 모두 확인한다. 되살리기는 아티스트가 마이페이지 "공연 영상"에서 같은 주소로 다시 넣는 것이다.
- 누가 지웠는지(본인, 운영자)는 가리지 않는다. 기록에는 지운 사유와 주체가 없다.
- 두 기록 표는 바꾸거나 지우지 않는다.

1. 접수 시각과 문의 내용을 기록한다(처리 순서 1과 같다).
2. 아래 첫 조회로 계정을 찾는다. 보낸 메일 주소가 가입 이메일과 같다는 것만으로 본인으로 보지 않는다. 첫 조회의 `email`이나 `phone`으로 따로 연락해 본인인지 확인한다([runbook board_post_takedown](./board_post_takedown.md) "작성자 요청의 본인 확인과 대상"과 같은 방식). 확인한 방법과 시각을 기록한다.
3. 본인 확인을 마친 뒤 둘째 조회 결과로 아래 표대로 회신한다. 결과(영상 ID)는 본인 확인한 연락처로만 보낸다. 요청 메일의 보낸 사람 주소로 답장하지 않는다.

첫 조회와 둘째 조회는 따로 실행한다. 둘째 조회는 이메일이 아니라 본인 확인을 마친 계정의 `artist_id`로 찾는다. 두 조회 사이에 그 계정이 탈퇴하고 같은 이메일로 새 계정이 가입하면, 이메일로 찾은 기록은 본인 확인한 사람이 아닌 새 계정의 것이기 때문이다(재가입하면 `artist_id`가 바뀐다).

요청 메일에 적힌 가입 이메일은 믿을 수 없는 값이라 `\set`으로 적지 않고 `\prompt`로 받는다. `\prompt` 줄을 먼저 하나만 입력하고, 안내가 나오면 값 한 줄을 그대로 붙여 넣는다. 그다음 나머지 SQL을 붙여 넣는다. 값은 `\bind` 매개변수로만 쓰이고, 형식 확인(`input_ok`)을 거친 뒤에만 조회한다. 형식 확인은 가입이 저장할 수 있는 이메일을 모두 받는다. 앞뒤 공백을 뗀 길이 3~320자(`users.email` 칸 길이, OAuth 가입 DTO 320자), `@` 포함, 제어 문자 없음만 본다. 한글 등 ASCII가 아닌 글자도 받는다. 가입은 이메일을 앞뒤 공백을 떼고 소문자로 저장하므로 조회도 `lower(btrim(...))`로 비교한다. 두 조회 모두 읽기 전용 접속에서 한다.

첫 조회(2단계, 계정 찾기):

```sql
\unset artist_email
\prompt '가입 이메일: ' artist_email

\set input_ok false
SELECT char_length(btrim($1::text)) BETWEEN 3 AND 320
   AND btrim($1::text) ~ '^.+@.+$'
   AND $1::text !~ '[[:cntrl:]]' AS input_ok
\bind :artist_email \gset
\if :input_ok
SELECT u.id AS artist_id, u.email, u.phone, u.role, u.status
FROM users u
WHERE u.email = lower(btrim($1::text))
\bind :artist_email \g
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

둘째 조회(3단계, 본인 확인 뒤). `\prompt`에는 첫 조회에서 본인 확인한 줄의 `artist_id`를 붙여 넣는다:

```sql
\unset artist_id
\prompt '본인 확인한 artist_id: ' artist_id

\set input_ok false
SELECT $1::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' AS input_ok
\bind :artist_id \gset
\if :input_ok
SELECT d.platform, d.video_id, max(d.deleted_at) AS last_deleted_at,
       EXISTS (
           SELECT 1 FROM performance_video_link_takedowns t
           WHERE t.platform = d.platform
             AND t.video_id = d.video_id
             AND (t.artist_id IS NULL OR t.artist_id = d.artist_id)
       ) AS taken_down,
       EXISTS (
           SELECT 1 FROM performance_video_links l
           WHERE l.artist_id = d.artist_id
             AND l.platform = d.platform
             AND l.video_id = d.video_id
       ) AS listed_now
FROM performance_video_link_deletions d
WHERE d.artist_id = $1::uuid
  AND d.platform IS NOT NULL
  AND d.deleted_at > now() - interval '35 days'
GROUP BY d.artist_id, d.platform, d.video_id
ORDER BY last_deleted_at DESC
\bind :artist_id \g
\else
\echo 입력 형식이 맞지 않다. 아무것도 실행하지 않았다.
\endif
```

| 결과 | 회신 |
|---|---|
| 첫 조회가 한 줄이 아님 | 계정을 찾지 못했다. 가입 이메일을 다시 받는다 |
| 첫 조회의 `role`이 `ARTIST`가 아님 | 공연 영상 링크는 아티스트 계정만 넣는다고 회신하고 끝낸다. 둘째 조회와 다시 넣으라는 안내를 하지 않는다 |
| 첫 조회의 `status`가 `SUSPENDED` | 정지 중에는 링크를 넣을 수 없다고 회신하고 끝낸다(추가는 `ACTIVE` 아티스트만) |
| 둘째 조회의 줄이 `listed_now` 참 | 이미 목록에 있다고 회신한다 |
| 둘째 조회의 줄이 `listed_now` 거짓이고, `taken_down` 참이거나, 접수 기록(메일함)에 일치하는 신고 처리가 있음(아래 목록) | 신고로 지운 영상이다. 이 절차로 되살리지 않는다. 신고가 잘못됐다는 이의면 그 신고의 접수 기록을 다시 확인하는 일로 넘긴다("공연 영상 링크 알림 문구") |
| 둘째 조회의 줄이 `listed_now`·`taken_down` 둘 다 거짓이고 접수 기록에도 일치하는 신고 처리가 없음 | 지운 시각과 정규 주소(`https://www.youtube.com/watch?v=<영상 ID>`, `https://vimeo.com/<영상 ID>`)를 알려 주고, 마이페이지 "공연 영상"에서 다시 넣어 달라고 회신한다. 제목은 기록에 없어 아티스트가 다시 쓴다. 해시가 있는 비공개 Vimeo 영상은 아티스트가 가진 원래 주소로 넣는다 |
| 둘째 조회가 0줄 | 바로 다시 넣으라고 안내하지 않는다. 사고로 링크가 사라진 동안 신고를 처리했으면 신고 처리 기록은 있어도 지운 링크 기록은 없어 0줄이 된다. 아티스트가 기억하는 영상 주소를 받아 플랫폼과 영상 ID를 얻는다("공연 영상 링크 찾기"의 주소 규칙). 먼저 DB를 본다: 읽기 전용 새 접속에서 "공연 영상 링크 신고 처리 기록 찾기"를 실행해, `artist_id`가 빈 줄이나 첫 조회의 `artist_id`와 같은 줄이 있으면 신고로 지운 영상으로 회신한다(위 `taken_down` 참 줄과 같다). 줄이 없으면 접수 기록(메일함)에서 그 영상 ID의 신고 처리를 아래 일치 조건으로 찾는다(35일이 지나 DB 기록이 지워진 신고). 일치하면 신고로 지운 영상으로 회신한다. 둘 다 없을 때만 35일 안에 이 계정에서 지운 링크 기록이 없다고 회신하고, 마이페이지에서 다시 넣을 수 있다고 안내한다 |

- 둘째 조회의 줄마다 표를 위에서부터 보고 처음 맞는 줄로 회신한다. 신고 뒤 같은 영상을 다시 넣었으면 `taken_down`과 `listed_now`가 함께 참이다. 그때는 지금 목록에 있다고 회신한다.
- 플랫폼이 빈 기록(사고로 행이 사라진 동안의 앱 삭제)은 영상을 몰라 나오지 않는다.
- 판정은 DB 기록(`taken_down`, 0줄이면 "신고 처리 기록 찾기")을 먼저 본다. DB에 신고 처리 기록이 없을 때만 접수 기록으로 보완한다. `taken_down`이 거짓이거나 둘째 조회가 0줄이고 DB에도 기록이 없으면, 회신 전에 접수 기록에서 그 영상 ID를 찾는다. 접수 기록은 처리한 신고마다 남고 35일이 지나도 지워지지 않아, 신고 처리 기록이 지워진 경우도 가린다. 신고 뒤 아티스트가 같은 링크 `id`로 앱 삭제를 다시 보내면 지운 링크 기록의 지운 시각이 바뀌어, 신고 처리 기록(35일)이 먼저 지워질 수 있다. 접수 기록은 그 뒤에도 남는다.
- 접수 기록은 신고 처리 기록과 같은 조건일 때만 일치로 본다. 플랫폼과 영상 ID가 같고, 사칭 대상이 적혀 있지 않거나(대상 불명, 저작권 등 영상 전체 신고) 문의한 아티스트다. 합동 공연 영상에서 다른 아티스트만 사칭 신고를 받았으면 일치가 아니다.
- 다시 넣은 링크는 새 `id`와 새 등록 번호를 받는다. 옛 기록이 있어도 후속 표 복원의 제외 기준에서 빠지지 않는다(ADR 01 15·16번).

### 공연 영상 링크 기록 만료 정리(앱 롤백 중)

앱만 이전 버전으로 되돌린 동안에만 쓴다. 평소에는 앱의 예약 정리가 1시간마다 두 기록 표(지운 링크 기록, 신고 처리 기록)에서 35일보다 오래된 기록을 지운다. 이전 앱에는 이 예약 정리가 없어, 그대로 두면 회원 번호와 영상 ID가 든 기록이 보유 기간(35일)을 넘겨 남는다([ADR external_links/01](../adr/external_links/01_performance_video_links.md) 마이그레이션 스케치 "롤백").

- 앱을 되돌린 날부터 하루 한 번 실행한다. 새 앱을 다시 배포하면 예약 정리가 이어받으므로 멈춘다.
- 하루 간격이라 34일보다 오래된 기록을 지운다. 그래야 어느 기록도 35일을 넘기지 않는다.
- 값을 넣는 곳이 없다. 쓰기 접속(`psql.sh --write`)에서 그대로 실행한다.
- 다른 트랜잭션이 잠근 기록은 기다리지 않고 건너뛴다. 건너뛴 기록은 다음 실행이 지운다.
- 잠금을 3초 안에 얻지 못하면(`55P03`) 아무것도 지우지 않고 끝난다. 그 접속은 Ctrl-D로 끝내고 새 접속에서 이 절을 처음부터 다시 실행한다("접속과 값 넣기").

```sql
\set ON_ERROR_STOP on

BEGIN;
SET TRANSACTION ISOLATION LEVEL READ COMMITTED;
SET LOCAL lock_timeout = '3s';
LOCK TABLE performance_video_links IN ROW EXCLUSIVE MODE;
DELETE FROM performance_video_link_deletions
WHERE (id, artist_id) IN (
    SELECT id, artist_id FROM performance_video_link_deletions
    WHERE deleted_at < now() - interval '34 days'
    FOR UPDATE SKIP LOCKED);
DELETE FROM performance_video_link_takedowns
WHERE id IN (
    SELECT id FROM performance_video_link_takedowns
    WHERE recorded_at < now() - interval '34 days'
    FOR UPDATE SKIP LOCKED);
COMMIT;
```

- `DELETE n` 두 줄이 나온다. 첫 줄은 지운 링크 기록, 둘째 줄은 신고 처리 기록에서 지운 개수다. 기록 값은 출력하지 않는다.
