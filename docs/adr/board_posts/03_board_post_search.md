# ADR: 자유게시판 게시글 검색

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-12-12** (NSU-255 설계 세션, 김동엽). Linear priority가 Medium이라 pstack architect는 돌리지 않았다. Flyway 마이그레이션(V35)과 계약 추가가 있어 위험도는 HIGH다(`AGENTS.md` 개발 워크플로).
- 관련: [14 게시판 API](../../api/14_board_posts.md) §0·§7·§10·§13.4, [00 공통 규칙 §5.1·§8](../../api/00_conventions.md), [15 행사 찾기 API §3.2](../../api/15_event_search.md)(쿼리를 그대로 읽는 선례), [ADR board_posts/01](./01_board_post_list_and_detail.md) 결정 3·6·7·8·9와 "분류마다 부분 인덱스(V33)", [ADR db_timeouts/00 결정 3·4](../db_timeouts/00_statement_and_socket_timeout.md), [ADR user_request_limit/00](../user_request_limit/00_per_account_request_limits.md), SSOT `BOARD-141`·`SEC-120`, NSU-255, NSU-59, NSU-220
- 선행 PR: 없다. 목록·상세(NSU-59, #419)와 V33은 main에 있다(2026-12-12 `f67c875d` 기준). 같은 파일을 고치는 게시글 수정(NSU-220, #433)은 2026-12-12 머지되어(`f0f22d16`) 이 브랜치에 합쳤다. 회원 탈퇴(NSU-167, #428)는 열려 있다(아래 "번호와 겹치는 PR").
- 번호: `board_posts/02`는 NSU-220(#433)의 `02_board_post_edit.md`가 쓴다. 그래서 이 ADR은 03이다.

---

## Decision

목록 API(`GET /api/v1/board-posts`)에 검색어 `q`를 더한다. 새 엔드포인트, 응답 필드, 오류 코드는 없다. 제목·본문의 trigram GIN 부분 인덱스 둘을 V35으로 더한다.

1. **모양**: `q`(선택)를 `category`·`cursor`·`size`와 함께 받는다. 정렬, 쪽 크기, cursor, 응답(`{items, nextCursor}`), 지운 글을 빼는 규칙은 목록과 같다. 결과는 같은 분류의 목록에서 맞는 글만 남긴 것이다. 관련도 순서, 강조 표시, 결과 수는 없다. `q`를 보내지 않으면 지금 목록과 같다.
2. **맞는 글**: 제목, 본문, 작성자 표시 이름(14 §4.1) 가운데 하나라도 검색어를 포함하면 맞는다. 검색어는 한 덩어리로 찾는다(가운데 공백도 글자다). 세 칸을 이어 붙여 찾지 않는다. 영문(A~Z) 대소문자는 구별하지 않는다(PostgreSQL `ILIKE`). 다른 문자의 대소문자 처리는 DB 로케일을 따르고 계약하지 않는다. `%`·`_`·`\`는 와일드카드가 아니라 글자다.
3. **작성자 이름**: 응답의 `author.name`과 같은 값으로만 맞는다. ARTIST는 활동명, EVENT_PARTNER는 소속이 있으면 소속, 없으면 담당자 이름이다. 탈퇴한 작성자와 프로필이 없는 작성자(`author.name = null`)는 이름으로 맞지 않는다. 소속이 있는 EVENT_PARTNER의 담당자 이름(화면에 보이지 않는 이름)으로도 맞지 않는다. 정지된 작성자는 목록처럼 이름이 보이므로 이름으로 맞는다.
4. **검색어 규칙**: 14 §3의 제목 규칙으로 정리하고 검사한다. 앞뒤 공백을 지운 뒤 1~100자(코드포인트)이고 제어 문자·U+2028·U+2029가 없어야 한다. 어기면 `400 VALIDATION_ERROR`다. `q=`(빈 값)와 공백만 든 값도 `400`이다. 검색하지 않으려면 `q`를 빼고 보낸다. `q`를 두 번 이상 보내면 `400 VALIDATION_ERROR`다. 쉼표는 글자다(`q=a,b`는 `a,b`를 찾는다). 퍼센트 인코딩이 틀린 쿼리는 00 §8대로 Spring 표준 `400`(`ProblemDetail`)이고, 검색어를 버린 목록을 주지 않는다.
5. **노출**: 검색 결과는 같은 분류 목록의 부분 집합이다. 지운 글은 나오지 않는다. 정지된 작성자의 글은 목록처럼 나온다. `author.name`이 `null`인 글(탈퇴한 작성자, 프로필이 없는 작성자)도 목록에 있으면 나오고, 제목·본문으로만 맞는다. 탈퇴한 작성자의 글을 목록에 남길지는 NSU-167(#428)이 정하고 검색은 목록을 따른다(#428은 탈퇴할 때 그 사람의 글을 지운다). 검색 문장은 목록 문장에 조건 하나를 더해 만든다. 그래서 목록의 열·조건이 바뀌면 검색도 같이 바뀐다. 테스트가 "검색 결과 = 목록에서 맞는 글만 남긴 것"과 "검색 문장에서 검색 조건을 빼면 목록 문장"을 강제한다.
6. **인덱스(V35)**: `pg_trgm` 확장과 trigram GIN 부분 인덱스 둘(`idx_board_posts_title_trgm`, `idx_board_posts_body_trgm`. `WHERE deleted_at IS NULL`, `fastupdate = off`)을 만든다. 3글자 이상의 드문 검색어는 두 인덱스와 V24의 작성자 유니크 인덱스를 비트맵 OR로 찾는다. 흔한 검색어는 목록 인덱스를 최신순으로 읽으며 거른다. 검색어에서 쓸 만한 trigram이 나오지 않으면(1~2글자, 기호·공백만 든 `---`, 한 글자 낱말만 든 `a-b`) 인덱스를 못 쓰거나 후보를 거의 줄이지 못한다. 그때 쪽 하나는 `board_posts`를 많아야 한 번 순차로 읽는다. 순차 읽기는 지운 글과 TOAST를 포함한 표 전체다(받아들인 위험). 비용은 글자 수가 아니라 패턴에서 나오는 trigram으로 갈린다. 두 인덱스는 이름이 아니라 정의 문자열(`pg_get_indexdef`) 두 개로 식별한다. 만드는 V35 끝, 배포 직전 확인, 지우는 롤백 SQL이 모두 같은 두 문자열로 판정한다(`IF NOT EXISTS`와 `DROP INDEX IF EXISTS`는 이름만 보기 때문이다).
7. **실행 계획**: 검색 트랜잭션의 첫 문장에서 `set_config('plan_cache_mode', 'force_custom_plan', true)`를 부른다. 그 트랜잭션 안의 문장만 검색어 값을 보고 계획을 세운다. generic plan은 검색어를 모른 채 최신순 인덱스를 거르는 계획을 골라, 드문 검색어가 10만 행에서 524ms 걸렸다(custom plan은 7ms 이하). 같은 트랜잭션에 수명 상한 10초(`transaction_timeout`)를 건다. `statement_timeout`(10초)은 문장마다 새로 재므로 문장 여러 개(프로필 둘, 후보 확인, 글, 표시 이름)의 합을 묶지 못한다. 넘으면 DB가 연결을 끊고 `500`이다. 거는 방식은 V33의 머리와 같은 짝이다. 첫 문장이 `set_config('transaction_timeout', :zero, true)`로 물려받은 타이머를 끄고, 바로 다음 문장이 `set_config('transaction_timeout', :limit, true)`(10초)와 `plan_cache_mode`를 함께 건다. 두 문장 사이에 앱 코드는 없다. 물려받은 값(역할·DB·연결 옵션의 `transaction_timeout`)이 무엇이든 같은 10초가 걸리므로, 그 값 때문에 검색만 실패하는 길이 없다. 보장 범위: DB 타이머는 둘째 문장에서 타이머를 건 때부터 `COMMIT` 처리 시작까지 10초를 묶는다(V33 설명과 같은 끝점). 그 구간에서 타이머가 끝나면 DB가 연결을 끊고 `500`이다. PostgreSQL은 커밋을 확정하는 처리 안에서 타이머를 끄므로, 그 지점을 지난 뒤 커밋이 길어진 요청은 10초를 넘어도 `200`일 수 있다. 그 앞(연결 대여, `BEGIN`과 격리 수준 설정, 첫 문장)은 앱 코드가 끼지 않는 드라이버 왕복이라 이 상한 밖이다. 검색어가 없는 목록은 두 문장을 보내지 않는다.
8. **같은 시점 읽기**: 작성자 이름 찾기, 글 찾기, 쪽의 작성자 이름 읽기를 읽기 전용 `REPEATABLE READ` 트랜잭션 하나에서 한다(ADR 01 결정 7과 같다). 그래서 이름으로 맞은 글과 응답의 이름이 같은 시점의 값이다.
9. **모듈 경계**: board는 프로필 표를 읽지 않는다. `CommunityAuthors`에 "표시 이름이 검색어에 맞는 작성자 id"를 묻는 메서드(`MANDATORY`)를 더하고, 아티스트·EVENT_PARTNER 프로필 모듈이 각자 자기 표에서 찾는다. EVENT_PARTNER의 "소속이 있으면 소속" 판단은 `EventPartnerProfiles`의 한 메서드를 표시와 검색이 함께 쓴다. board는 받은 id를 배열 하나로 `author_id = ANY(:authorIds)`에 넘긴다. `board.application`(6개)과 `community.author`(2개)의 공개 타입 수는 그대로다.
10. **요청 한도**: 쓰지 않는다. 외부 비용이 없고 기록을 쓰지 않는 `GET`에는 한도를 두지 않는다(ADR user_request_limit/00, ADR 01 결정 8). 비용 상한, 남용 신호, 다시 볼 조건은 "읽기 비용과 감지"에 있다.
11. **로그**: 검색어는 앱 로그에 남기지 않는다. 이름이나 연락처가 들어갈 수 있다(14 §9와 같은 이유). 테스트가 실제 Tomcat으로 강제한다. nginx 접근 로그는 쿼리 없이 경로만 남긴다(ADR logging/00). nginx 오류 로그는 앱이 502·504를 낼 때 쿼리가 든 요청 줄을 남길 수 있다. 막으려면 게시판 목록 경로의 nginx `error_log /dev/null`이 필요하다. 이 PR이 `backend/deploy/nginx/demo.conf.template`에 `location = /api/v1/board-posts`(`error_log /dev/null`)를 더한다.
12. **오류 코드**: 새 코드는 없다. `VALIDATION_ERROR`와 Spring 표준 `ProblemDetail`을 다시 쓴다.
13. **외부 서비스**: 쓰지 않는다. 외부 데이터·서비스가 필요 없는 기능이라 `public-api-scout`는 돌리지 않았다.

## Context

- NSU-255(2026-12-12, priority Medium): 자유게시판 화면의 검색창(제목·내용·작성자)이 서버의 글을 찾게 한다. 완료 조건은 셋이다. 검색 계약이 14에 있고 그 테스트 기준이 통합 테스트로 통과한다. 결정과 뺀 것이 ADR에 있다. 프론트 연결 요청 초안이 있다.
- 2026-12-12 사용자 지시: 화면은 있는데 API가 없는 남은 항목을 모두 시작한다(화면-API 대조).
- 화면(`frontend/src/features/board/board-page.jsx`): 분류 탭과 검색창이 함께 걸린다. 지금은 브라우저에 있는 글에서 제목·내용·작성자를 이어 붙인 문자열을 대소문자 무시 부분 일치로 거른다.
- ADR 01 결정 6은 서버 검색을 뺐다. AC 밖이고 한국어 부분 검색 인덱스는 Flyway(HIGH)라는 이유였다. 나중에 쿼리 파라미터를 더하는 것은 breaking change가 아니라고 적었다.
- 14 §13.1: "모르는 쿼리 파라미터는 무시한다. 검색 파라미터는 없다." 그래서 지금 `q`를 보내도 오류 없이 무시된다.
- 목록 문장은 `BoardPostStore`의 고정 SQL 6개다(분류 없음·모집·자유 × 첫 쪽·다음 쪽). 분류는 부분 인덱스(V33)를 쓰려고 SQL 상수로 쓴다(ADR 01 결정 9).
- 작성자 이름은 `board_posts`에 없다(`SEC-120`). `CommunityAuthors.displayOf`가 쪽마다 프로필 표에서 읽는다.
- SSOT(v1.33 초안): `BOARD-141`의 최소 기능(등록, 목록 조회, 상세 조회)에 검색은 없고, 게시판 검색을 정한 요구사항(`SEARCH-*`)도 없다. 최소 기능 밖의 추가라 SSOT는 고치지 않는다(목록에 분류 필터를 더한 ADR 01과 같다).
- 위험도: 인덱스 없이 `ILIKE`만 쓰는 안은 마이그레이션이 없어 MEDIUM으로 남을 수 있었다. 지휘 세션이 pg_trgm 설계로 진행하고, 인덱스 없는 안은 비교표의 한 열로 남기기로 정했다(2026-12-12 인계 문서).

## Rationale

### 목록에 `q`를 더하는 것

| 관점 | A. 목록에 `q`(채택) | B. 검색 전용 엔드포인트(`GET /api/v1/board-posts/search`) |
|---|---|---|
| 정확성 | 목록 문장에 조건 하나를 더해 만들므로 정렬·cursor·노출 규칙이 목록과 어긋날 수 없다 | 같은 규칙을 두 곳에 두어 한쪽만 바뀔 수 있다 |
| 보안 | 차이 없음(같은 인증, 같은 노출) | 차이 없음 |
| 성능 | 차이 없음(같은 문장) | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 분류·검색어·cursor가 한 요청에서 섞인다. 필터를 더해도 같은 모양이다 | 분류 필터를 두 곳에 다시 둔다 |
| 운영 부담 | 감시할 경로가 하나다(nginx `nsu_access`의 같은 경로) | 경로가 둘이다 |
| 사용자 경험 | 화면이 목록 상태 하나(분류, 검색어, cursor)로 부른다. 검색어를 지우면 같은 목록으로 돌아간다 | 검색할 때와 아닐 때 다른 API를 부른다 |
| 구현량 | 파라미터 하나와 조건 하나 | 엔드포인트·문서·테스트가 한 벌 더 |

- 권장 이유: 정확성과 사용자 경험에서 A가 낫고 나머지는 같거나 A가 작다. 행사 찾기(15)는 조건이 많고 기존 목록이 없어 전용 엔드포인트지만, 게시판은 같은 정렬의 목록이 이미 있다.

### 일치 방식과 인덱스

#### 측정 (2026-12-12 설계 세션)

일회용 컨테이너(`pgvector/pgvector:0.8.6-pg18`, PostgreSQL 18.6, DB 로케일 libc `en_US.utf8`, pg_trgm 1.6)에서 쟀다. 테스트·로컬 DB와 같은 이미지다. 캐시가 찬 상태의 값이다.

| 무엇 | 결과 |
|---|---|
| 인덱스 없이 드문 검색어(약 10만 행, 표 86MB, 지우지 않은 글 약 9.7만~9.9만) | 약 400~450ms. 지우지 않은 글을 모두 읽는다 |
| GIN 둘 + custom plan, 3글자 이상 검색어 | 0.1~7ms. 드문 검색어는 `BitmapOr`, 흔한 검색어는 최신순 인덱스를 거르다 21건에서 멈춘다 |
| GIN 둘 + generic plan, 드문 검색어 | 524ms. 최신순 인덱스를 끝까지 거른다 |
| 1~2글자 드문 검색어 | 약 400ms. trigram이 없어 인덱스를 못 쓴다 |
| trigram이 없는 3글자 이상(`---`, `!!!`)과 적은 검색어(`a-b`) | `---`·`!!!` 약 0.64초(`Seq Scan`, 버퍼 약 1.3만), `a-b` 약 0.38초(`Bitmap Heap Scan`이 후보 약 4.7만 건을 다시 확인). 맞는 글 0건, 약 10.2만 행(지우지 않은 글 9.9만). 설계 리뷰 뒤에 쟀다 |
| 인덱스 만들기(10만 행) | 제목 0.43초·11~12MB, 본문 6.95초·110~132MB |
| 인덱스 만들기(1만 행, 표 8,984kB) | 본문 0.66초·14MB |
| 쓰기(GIN 둘, `fastupdate = off`) | 작성 한 건 약 0.54ms, 제목·본문 수정 한 건 약 1.15ms |
| 작성자 조건(`author_id = ANY`) | 300명 배열 1.3~2.1ms. 2만 명 배열은 계획 6~7ms, 실행 0.6~2.6ms |
| 프로필 이름 찾기(프로필 10만, 인덱스 없음) | 20~40ms |
| 로케일 | `en_US.utf8`·`C.UTF-8`(libc)은 `show_trgm('공연장')`이 4개다. libc `C`와 builtin(ctype `C`)은 빈 배열이라 한글 검색이 인덱스를 못 쓴다(결과는 같다) |

3,000행(V24·V33·V35 모양의 인덱스, 짧은 한국어 글, `ANALYZE` 뒤)에서 검색 문장 6개의 custom plan 모양도 봤다. 검색어는 넷이다(드문 5글자 40건, 흔한 4글자 630건, 흔한 2글자 1,171건, 드문 2글자 0건). 작성자 배열은 빈 것과 3명이다. 48개 계획이 아래 셋으로 나뉜다.

| 검색어 | 분류 없음·모집·자유, 첫 쪽·다음 쪽 |
|---|---|
| 드문 3글자 이상 | `Limit → Sort → Bitmap Heap Scan → BitmapOr`(제목 trigram, 본문 trigram, 작성자 유니크 인덱스) |
| 흔한 검색어(2글자 포함) | `Limit → Index Scan`(그 분류의 목록 인덱스, `Filter`). `Sort` 없음 |
| 드문 2글자 | `Limit → Sort → Seq Scan`(모집 다음 쪽만 모집 인덱스의 `Bitmap Heap Scan`) |

#### 선택지 비교

| 관점 | A. pg_trgm GIN 부분 인덱스 둘(채택) | B. 인덱스 없이 `ILIKE` | C. pg_trgm GiST | D. pg_bigm(2-gram) |
|---|---|---|---|---|
| 정확성 | 차이 없음. 인덱스는 후보만 고르고 `ILIKE`가 다시 확인한다 | 차이 없음 | 차이 없음 | 차이 없음 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | trigram이 나오는 드문 검색어 7ms 이하. trigram이 없거나 적은 드문 검색어(1~2글자, 기호만 등)만 한 번 읽기(10만 행 약 0.4~0.65초) | 드문 검색어마다 한 번 읽기(10만 행 400~450ms) | 검색은 GIN보다 느리고 쓰기는 빠르다(PostgreSQL 문서의 일반론). 재지 않았다 | 2글자도 인덱스를 쓴다. 재지 않았다 |
| 메모리(디스크·캐시) | 10만 행에서 약 120~145MB(표 86MB보다 크다) | 없음 | GIN보다 작다(일반론). 재지 않았다 | GIN 이상(2-gram이 더 많다). 재지 않았다 |
| 확장성 | 드문 검색어의 비용이 글 수와 거의 무관하다. trigram이 없거나 적은 검색어만 글 수에 비례한다 | 모든 드문 검색어가 글 수에 비례한다 | A와 비슷 | 1글자만 글 수에 비례 |
| 운영 부담 | 마이그레이션 하나와 배포 직전 확인. 신뢰 확장이고 RDS가 지원한다 | 없음 | A와 같다 | 테스트·로컬 이미지와 RDS에 없다. 이미지(강석윤 님 영역)와 배포 DB부터 바꿔야 한다 |
| 사용자 경험 | 대부분 검색이 바로 나온다. trigram이 없거나 적은 드문 검색어만 글이 많아지면 느려진다 | 글이 늘수록 모든 검색이 느려진다 | A와 비슷 | 가장 고르다 |
| 구현량 | V35, 인덱스 정의 검사, 실행 계획 테스트 | 가장 적다 | A와 같다 | 이미지·배포 변경까지 |

- 권장 이유: 정확성·보안은 같다. 성능·확장성·사용자 경험에서 A가 B보다 낫고, D는 지금 쓸 수 없다. 검색이 쓰기보다 많은 화면이라 C보다 GIN을 고른다. A의 비용은 쓰기 약 1ms와 디스크다. 게시글 쓰기는 계정별 한도(`BOARD_POST`, 한 시간 35건)로 묶여 있다.
- `fastupdate = off`: 쓰기마다 바로 인덱스에 넣는다. 켜면 대기 목록에 모았다가 한꺼번에 넣어, 가끔 한 쓰기가 길어지고 대기 목록이 길면 검색도 그만큼 더 읽는다. 게시글 쓰기는 적어 쓰기마다 넣는 비용(약 1ms)이 작다.
- 부분 인덱스(`WHERE deleted_at IS NULL`): 검색 문장이 목록처럼 `deleted_at IS NULL`을 쓴다. 지운 글은 제목·본문이 `NULL`이라 넣을 것이 없지만, 조건을 목록 인덱스(V24·V33)와 맞춘다.

#### 1~2글자 검색어

| 관점 | A. 1글자부터 받는다(채택) | B. 3글자 이상만 받는다(짧으면 `400`) | C. 2글자 이상만 받는다 |
|---|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 | 차이 없음 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 1~2글자 드문 검색어는 쪽마다 한 번 읽기(10만 행 약 400ms). 시연 규모(수십 건)는 1ms 안팎 | 모든 검색이 인덱스를 쓴다 | A와 같다(2글자도 인덱스를 못 쓴다) |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 1~2글자만 글 수에 비례 | 글 수와 무관 | A와 같다 |
| 운영 부담 | "읽기 비용과 감지"의 신호로 본다 | 없음 | A와 같다 |
| 사용자 경험 | `공연`·`밴드`·`기타`처럼 흔한 두 글자 낱말을 찾는다 | 한국어 두 글자 낱말을 못 찾는다 | 한 글자만 막는다 |
| 구현량 | 차이 없음 | 길이 검사 하나 | 길이 검사 하나 |

- 권장 이유: 사용자 경험에서 B는 한국어 검색의 큰 부분(두 글자 낱말)을 막는다. A의 비용은 1~2글자 드문 검색어의 한 번 읽기이고, 지금 규모에서 작으며 다시 볼 조건이 있다. C는 A보다 나은 점이 없다.
- 길이 하한으로는 이 비용을 막지 못한다. 3글자 이상이어도 기호만 든 검색어(`---`)는 trigram이 없고, 한 글자 낱말만 든 검색어(`a-b`)는 후보를 거의 줄이지 못한다(측정표). 그래서 이 표는 두 글자 낱말을 받을지만 정한다. 비용은 패턴과 상관없이 "읽기 비용과 감지"의 한 번 읽기와 수명 상한(결정 7)으로 묶는다.

### 실행 계획: 검색 트랜잭션만 custom plan

| 관점 | A. 검색 트랜잭션 첫 문장에서 `set_config(..., true)`(채택) | B. 그대로(`auto`) | C. 역할·DB 설정의 `plan_cache_mode` | D. 검색 문장만 pgjdbc `prepareThreshold=0` |
|---|---|---|---|---|
| 정확성 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 보안 | 차이 없음. 요청 값이 설정에 들어가지 않는다 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 검색어마다 맞는 계획(7ms 이하). 실행마다 계획을 세운다(1ms 안팎) | pgjdbc가 다섯 번째 실행부터 서버 prepared statement를 쓰면 plancache가 generic plan을 고를 수 있다. 드문 검색어 524ms | A와 같지만 모든 문장이 매번 계획을 세운다 | A와 같다 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 글이 늘어도 계획이 검색어를 본다 | generic plan의 비용이 글 수에 비례한다 | A와 같다 | A와 같다 |
| 운영 부담 | 설정이 코드 한 곳(검색 트랜잭션)에 있고 테스트가 순서를 강제한다. `is_local = true`라 트랜잭션이 끝나면 풀의 연결에 남지 않는다 | 없음 | 배포 설정(강석윤 님 영역)이고 모든 문장에 영향을 준다 | JdbcClient 밖에서 드라이버 문장 객체를 다뤄야 한다 |
| 사용자 경험 | 검색이 고르게 빠르다 | 같은 검색이 몇 번째 요청이냐에 따라 느려진다 | A와 같다 | A와 같다 |
| 구현량 | 문장 하나와 테스트 | 없음 | 설정 하나와 다른 문장의 회귀 확인 | 드라이버 API |

- 권장 이유: B는 측정에서 성능과 사용자 경험이 틀렸다. A·C·D는 성능이 같고, A만 영향 범위가 검색 트랜잭션 하나다.
- ADR 01은 목록에 같은 설정(선택지 E)을 쓰지 않았다. 목록은 분류마다 부분 인덱스(V33)로 generic plan도 맞는 인덱스를 썼고, custom plan이 고치지 못하는 데이터도 있었다. 검색은 다르다. 좋은 계획이 값(드문 검색어인지, 3글자 이상인지)에 달려 generic plan 하나로 맞출 수 없다.
- `set_config`는 읽기 전용 트랜잭션에서도 된다. 상한 규칙(`DatabaseTimeoutRules`)은 `plan_cache_mode`의 `set_config`를 보지 않는다. `transaction_timeout`의 `set_config`(결정 7)는 그 규칙이 허용한 파일(`SET_CONFIG_FILES`)에서 바인드 값과 리터럴 `true`로만 쓸 수 있다. 그래서 그 문장을 둘 `BoardPostStore`를 목록에 더한다. `0`도 바인드 값(`:zero`)으로 넘긴다.
- 트랜잭션 안에서 `set_config('transaction_timeout', …, true)`를 부르면 그때부터 타이머가 돈다. 일회용 컨테이너에서 1초를 건 뒤 0.6초씩 두 번 쉬면 `terminating connection due to transaction timeout`으로 연결이 끊겼다.
- PostgreSQL은 이미 도는 타이머를 새 값으로 줄이지 않는다. 세션에 30초를 걸어 둔 연결에서 1초만 걸면 1.2초를 쉬어도 끊기지 않았고, `0`으로 먼저 끈 뒤 1초를 걸면 끊겼다(일회용 컨테이너). 그래서 끄는 문장을 먼저 둔다. `MusicTransactions.limitLifetime`(물려받은 값이 0일 때만 걸고, 길면 `500`)을 따르지 않은 이유다. 그 방식은 물려받은 값이 10초보다 긴 DB에서 모든 검색을 `500`으로 만든다(설계 리뷰 지적).

### 작성자 이름

| 관점 | A. 프로필 모듈이 맞는 작성자 id를 주고 board가 `= ANY`로 거른다(채택) | B. board SQL이 프로필 표를 조인한다 | C. 작성자 검색을 뺀다 |
|---|---|---|---|
| 정확성 | 표시 규칙(소속이 있으면 소속) 한 곳을 표시와 검색이 함께 쓴다 | 표시 규칙을 SQL에 다시 써 Java와 어긋날 수 있다 | 화면의 작성자 검색이 사라진다 |
| 보안 | 탈퇴·숨은 이름 제외가 표시 이름과 같다 | 어긋나면 숨은 담당자 이름이나 탈퇴한 사람의 이름으로 글이 걸린다 | 차이 없음 |
| 성능 | 프로필 표를 한 번씩 읽고(프로필 10만에서 20~40ms) 배열 하나를 넘긴다. 2만 명 배열은 계획 6~7ms | 조인 계획이 검색어·분류마다 갈라진다. 재지 않았다 | 가장 빠르다 |
| 메모리 | 후보 id 배열(1만 명이면 약 160KB) | 차이 없음 | 없음 |
| 확장성 | 후보 수에 비례한다. 1만 명을 넘으면 경고 로그를 남긴다(수만, 이름 없이) | 표 크기에 비례 | 해당 없음 |
| 운영 부담 | 모듈 경계 그대로 | board가 다른 모듈의 표에 묶인다 | 없음 |
| 사용자 경험 | 화면처럼 작성자로도 찾는다 | A와 같다 | 작성자로 못 찾는다 |
| 구현량 | 프로필 모듈마다 메서드 하나, `CommunityAuthors` 메서드 하나 | SQL 하나 | 없음 |

- 권장 이유: 정확성·보안에서 A만 표시 규칙과 검색 규칙이 한 코드다. 사용자 경험에서 C는 화면 기능을 줄인다.
- 이름을 `board_posts`에 복사해 함께 찾는 안은 14 §9의 원칙(작성자 이름을 게시글에 복사하지 않는다. `SEC-120`에서 끌어냈다)에 어긋나 비교하지 않았다.
- 작성자 이름 검색은 표시 이름이 같은 작성자들의 글을 모아 보는 효과가 있다. ADR 01은 작성자별 목록을 뺐다(작성자 id를 응답에 주지 않는다). 검색은 id를 주지 않고, 목록 항목에 이미 보이는 이름으로만 찾는다. 그래서 화면에서 알 수 있는 정보가 늘지 않는다. 이름이 같은 두 작성자는 구별하지 않는다. 작성자별 목록은 그대로 프로필 공개(NSU-79) 때 정한다.
- 순서: 두 프로필 표에서 이름이 맞는 후보를 고른다. EVENT_PARTNER는 SQL이 담당자 이름과 소속이 각각 맞는지 돌려주고, Java가 표시 규칙(`hasOrganization`)으로 어느 쪽을 볼지 정한다. 그다음 `users`에서 역할·상태를 읽어 탈퇴한 계정과 역할이 다른 프로필을 뺀다(`displayOf`의 `ids` 규칙과 같다). `users`는 기존 `findAllByIdIn`으로 1,000명씩 나눠 읽는다.
- 프로필 이름에는 인덱스를 두지 않는다. 프로필은 계정 수만큼이고 이름이 짧다(활동명 40자, 소속 60자).

### 검색어 규칙

- 제목 규칙(14 §3)을 쓰는 이유: 검색창은 제목처럼 한 줄 입력이다. 같은 정리(앞뒤 공백·NBSP·폭 없는 공백 지움)를 써야 제목을 복사해 붙인 검색이 그 글을 찾는다.
- 100자 상한: 제목 상한과 같다. 더 긴 검색어는 맞는 글이 거의 없고, 상한이 있어야 행 하나의 `ILIKE` 비용이 묶인다.
- 빈 `q`를 `400`으로: "검색하지 않음"을 파라미터를 빼는 것 하나로 둔다. 빈 값을 목록으로 받으면 검색어를 잃은 화면 버그가 오류 없이 지나간다.
- 반복 `q`를 `400`으로: ADR 01 결정 3(같은 이름 두 번은 `400`)을 따른다. Spring의 `@RequestParam String`은 반복 값을 쉼표로 이어 `q=a&q=b`와 `q=a,b`를 구별하지 못한다. 그래서 컨트롤러가 쿼리를 `MultiValueMap`으로 받아 `q`의 값 개수를 직접 본다(15의 `EventSearchParameters`와 같은 방식). `cursor`·`size`·`category`는 쉼표가 형식 오류라 지금 방식으로도 `400`이다.
- 이스케이프: Spring Data JPA의 `EscapeCharacter.DEFAULT.escape`로 바꾸고 앞뒤에 `%`를 붙인다. 이 메서드는 이스케이프 문자 `\`를 먼저, 그다음 `_`·`%` 앞에 `\`를 붙인다(4.1.3 바이트코드로 확인). PostgreSQL `LIKE`·`ILIKE`의 기본 이스케이프 문자가 `\`라 SQL에 `ESCAPE`를 쓰지 않는다. 바꾼 값은 `global.text.LikePattern` 하나로 다닌다. 프로필 모듈이 날 검색어를 패턴으로 쓰지 못하게 하는 타입이다.
- 유니코드 정규화(NFC)는 하지 않는다(Excluded).

### 노출과 문장

- 검색 문장 6개는 목록 문장 6개의 `WHERE` 끝에 `AND (title ILIKE :pattern OR body ILIKE :pattern OR author_id = ANY(:authorIds))`를 더한 것이다. 같은 조각(SELECT 열, 조건, 정렬)으로 만든다. 그래서 NSU-220(#433)이 SELECT에 `edited_at`을 더하면 검색 응답에도 `editedAt`이 함께 온다. 이 PR은 목록 문장을 바꾸지 않는다. ADR 01의 실행 계획 테스트가 그대로 지킨다. 테스트는 검색 문장에서 검색 조건을 빼면 같은 분류·쪽의 목록 문장과 글자까지 같은지 본다(14 §10 "검색의 SQL 문장"). 분류는 여전히 SQL 상수다(ADR 01 결정 9).
- 작성자 id는 배열 하나로 넘긴다. `IN (?, ?, …)`으로 펼치면 후보 수만큼 바인딩이 늘어 드라이버의 바인딩 수 한계에 걸릴 수 있고, 문장 모양이 요청마다 달라진다.
- 작성자 후보가 없으면 빈 배열을 넘긴다. 빈 배열의 `= ANY`는 어느 행에도 맞지 않는다(3,000행 계획에서 확인).
- #433은 SELECT 열만 바꾸고 목록 조건은 그대로다(2026-12-12 #433 브랜치 기준. 숨김은 NSU-193). 이후 이슈가 목록 조건을 더하면 검색 문장도 같은 조각에서 만들어져 함께 바뀐다. "검색 결과 = 목록에서 맞는 글" 테스트와 위의 문장 비교 테스트가 어긋남을 잡는다.

### 읽기 비용과 감지

- 쪽 하나의 상한: 게시글을 많아야 한 번 읽는다. 인덱스 순서(흔한 검색어)면 지우지 않은 글이고, 순차(trigram이 없거나 적은 검색어)면 지운 글과 TOAST를 포함한 표 전체다(10.2만 행, 표 90MB에서 버퍼 약 1.3만). 그 밖에 프로필 표 둘을 한 번씩, `users`를 후보 1,000명마다 한 번 읽는다. 돌려주는 행은 목록처럼 쪽 크기 + 1개다. 문장마다 10초(`statement_timeout`), 검색 트랜잭션 전체 10초(`transaction_timeout`, 결정 7)다. 넘으면 `500`이다(db_timeouts/00 결정 3). 그래서 검색 한 건은 수명 상한을 거는 문장부터 `COMMIT` 처리 시작까지 10초 안에 끝나거나 `500`이다(보장 범위는 결정 7). 검색어가 없는 목록은 지금처럼 문장마다 10초다.
- 가장 비싼 요청: trigram이 없거나 적은 드문 검색어(1~2글자, `---`, `a-b`. 10만 행 약 0.4~0.65초). 흔한 검색어가 오래된 글에만 있으면 최신순 인덱스를 거의 끝까지 읽는다(역시 한 번이지만 힙을 인덱스 순서로 읽어 순차보다 느릴 수 있다. 재지 않았다). 캐시가 빈 상태와 시연 RDS(db.t4g.micro)의 시간도 재지 않았다.
- 지금 규모: 시연 서버는 허용 목록 계정만 글을 쓴다(14 §2). 글이 수십 건이면 어떤 검색도 1ms 안팎이다.
- 한도를 두지 않는 이유: `SEC-118`(Rate Limiting)의 적용 범위는 ADR user_request_limit/00이 정했고, 그 규칙은 외부 비용이나 기록이 있는 `GET`에만 한도를 단다. 검색의 쪽 하나 최악 비용(trigram이 없거나 적은 드문 검색어의 한 번 읽기)은 목록보다 크다. 그 비용은 쪽마다 한 번 읽기와 검색 트랜잭션의 수명 상한 10초로 묶이고, 지금 규모(수십 건)에서는 1ms 안팎이다. 부하가 보이면 계정별 읽기 한도를 함께 본다(아래 "다시 볼 조건").
- 알아챌 신호: 시연 서버 nginx 접근 로그(`nsu_access`)의 `/api/v1/board-posts` 처리 시간. 검색어는 쿼리라 그 로그에 없다(경로만 남는다). 작성자 후보가 1만 명을 넘으면 앱이 경고 로그(수만)를 남긴다.
- 다시 볼 조건: `pg_table_size('board_posts')`가 45MB를 넘거나(trigram이 없는 드문 검색어가 약 0.2~0.3초가 되는 크기), 게시판 경로에서 1초를 넘는 요청이 이어지면 다시 잰다. 순차 읽기는 지운 글도 읽으므로 지우지 않은 글 수가 아니라 표 크기로 본다. 그때 2-gram 인덱스(pg_bigm 등)와 계정별 읽기 한도(ADR 01의 조건)를 함께 본다.

### V35 마이그레이션

#### V35 스케치

```sql
-- 게시글 검색(14 §13.4, ADR board_posts/03 결정 6). 제목·본문의 trigram 부분 인덱스를 둔다.
-- 누적 10초와 락 3초는 V33과 같다(db_timeouts/00 결정 4).
SET LOCAL transaction_timeout = 0;
SET LOCAL transaction_timeout = '10s';
SET LOCAL lock_timeout = '3s';

-- 신뢰 확장이라 DB에 CREATE 권한이 있는 계정이 만든다. 이미 있으면 권한 없이도 그대로 지나간다.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- 만드는 동안 쓰기를 막는다(읽기는 막지 않는다).
-- IF NOT EXISTS: 인덱스는 커밋됐는데 Flyway 기록이 커밋되기 전에 멈춘 DB에서 다시 돌아도 실패하지 않는다.
CREATE INDEX IF NOT EXISTS idx_board_posts_title_trgm ON board_posts USING gin (title gin_trgm_ops)
    WITH (fastupdate = off) WHERE deleted_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_board_posts_body_trgm ON board_posts USING gin (body gin_trgm_ops)
    WITH (fastupdate = off) WHERE deleted_at IS NULL;

-- IF NOT EXISTS는 이름만 본다. 다른 표가 같은 이름을 쓰거나 정의가 다르거나 무효 인덱스여도 지나가므로 여기서 확인한다.
-- 아니면 예외로 이 파일 전체가 되돌아가고 앱이 뜨지 않는다.
DO $$
BEGIN
    IF (SELECT count(*)
          FROM pg_index i
         WHERE i.indrelid = 'public.board_posts'::regclass
           AND i.indisvalid
           AND pg_get_indexdef(i.indexrelid) IN (
               'CREATE INDEX idx_board_posts_title_trgm ON public.board_posts USING gin (title gin_trgm_ops) WITH (fastupdate=off) WHERE (deleted_at IS NULL)',
               'CREATE INDEX idx_board_posts_body_trgm ON public.board_posts USING gin (body gin_trgm_ops) WITH (fastupdate=off) WHERE (deleted_at IS NULL)')) <> 2 THEN
        RAISE EXCEPTION 'board_posts의 trigram 인덱스 둘이 V35 정의와 다르다(같은 이름의 다른 객체가 있을 수 있다)';
    END IF;
END $$;
```

인덱스 정의 검사와 배포 직전 확인이 맞춰 볼 `pg_indexes.indexdef`(일회용 컨테이너에서 받은 모양):

```text
CREATE INDEX idx_board_posts_body_trgm ON public.board_posts USING gin (body gin_trgm_ops) WITH (fastupdate=off) WHERE (deleted_at IS NULL)
CREATE INDEX idx_board_posts_title_trgm ON public.board_posts USING gin (title gin_trgm_ops) WITH (fastupdate=off) WHERE (deleted_at IS NULL)
```

- `CREATE INDEX CONCURRENTLY`는 쓰지 않는다. 앱 기동 마이그레이션에 넣지 않는 규칙이다(db_timeouts/00 결정 4).
- 확장 선례: V1(`vector`), V13(`btree_gist`)이 `CREATE EXTENSION IF NOT EXISTS`를 쓴다.

#### 잠금과 순서

- `CREATE EXTENSION`은 `board_posts`를 잠그지 않는다.
- 첫 `CREATE INDEX`가 `board_posts`에 `SHARE` 락을 잡고 커밋까지 쥔다. 작성·수정·삭제(`ROW EXCLUSIVE`)는 기다리고, 목록·상세·검색(`ACCESS SHARE`)은 막히지 않는다. 3초 넘게 기다린 쓰기는 앱의 잠금 상한으로 `503 BOARD_POST_BUSY`다(14 §7.2).
- 락을 3초 안에 얻지 못하거나(`lock_timeout`), `SET`부터 커밋 시작까지 10초를 넘으면(`transaction_timeout`) 파일 전체가 되돌아간다. 앱이 뜨지 않아 배포가 실패하고 데이터는 바뀌지 않는다(V33과 같다, ADR 01 "잠금과 순서").
- Flyway는 마이그레이션과 기록을 연결 둘로 따로 커밋한다(ADR 01 "잠금과 순서"). V35이 커밋된 뒤 기록이 커밋되기 전에 앱이 멈추면 다음 기동에서 V35이 다시 돈다. `IF NOT EXISTS`라 확장·인덱스가 그대로 지나가고 기록만 남는다. V33처럼 사람이 돌리는 복구 파일이 필요 없다.
- 이미 인덱스가 있어도 `CREATE INDEX IF NOT EXISTS`는 표에 `SHARE` 락을 잡은 뒤 이름을 본다(일회용 컨테이너의 `pg_locks`로 확인). 만들 것이 없어 바로 커밋되므로 짧다.
- `IF NOT EXISTS`는 이름만 본다. 같은 스키마의 다른 표·객체가 그 이름을 쓰거나, 정의가 다르거나, 무효 인덱스여도 지나간다. 그래서 V35 끝의 `DO` 블록이 `board_posts`에 두 정의의 유효 인덱스가 있는지 보고, 아니면 예외로 파일 전체를 되돌린다. 일회용 컨테이너에서 다른 표에 `idx_board_posts_body_trgm`을 둔 경우 `already exists, skipping` 뒤 이 블록이 실패하는 것과, 정의가 같은 DB에서는 지나가는 것을 확인했다. 배포 직전 확인은 같은 판정을 배포 전에 미리 하고, CI의 인덱스 정의 검사가 빈 DB에서 정의를 본다. `DO` 블록은 V8·V29가 먼저 썼다.

#### 배포 직전 확인

V35을 담은 앱을 배포하기 직전에 대상 DB에서 아래를 차례로 돌린다. 방식은 ADR 01 "배포 직전 확인"과 같다. 읽기 전용이고, 앱을 멈추지 않으며, 결과(조회 값과 판정 번호)를 배포 기록에 남긴다. 표나 기록이 없으면 그 표를 읽는 조회는 생략한다. 앞 배포가 실패해 V35 이미지 컨테이너가 재시작을 되풀이하면, ADR 01의 첫머리대로 기존 롤백(`deploy-backend.sh <V35 전 정상 태그>`)으로 V35 파일이 없는 이미지로 바꾼 뒤 (나)·(다)를 다시 읽어 판정한다.

```sql
-- (가) 서버, 표와 기록, 확장, 로케일
SHOW server_version_num;
SELECT to_regclass('public.board_posts') AS board_posts,
       to_regclass('public.flyway_schema_history') AS flyway_history;
SELECT name, installed_version FROM pg_available_extensions WHERE name = 'pg_trgm';
SELECT has_database_privilege('<앱 DB 계정>', current_database(), 'CREATE') AS can_create_extension;
SELECT datlocprovider, datctype FROM pg_database WHERE datname = current_database();
-- (나) 기록. flyway_history가 있을 때만. V33·V35은 번호가 바뀌어도 설명으로 찾는다
SELECT version, description, success
  FROM flyway_schema_history
 WHERE version = '24'
    OR description IN ('replace board post category index', 'add board post search indexes')
 ORDER BY installed_rank;
-- (다) 표. board_posts가 있을 때만
SELECT count(*) AS row_count, pg_table_size('board_posts') AS table_bytes FROM board_posts;
-- 두 이름은 public 전체에서 찾는다(다른 표의 인덱스, 표·시퀀스 같은 다른 객체 포함)
SELECT c.relname, c.relkind, i.indrelid::regclass AS on_table, i.indisvalid, pg_get_indexdef(c.oid) AS indexdef
  FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  LEFT JOIN pg_index i ON i.indexrelid = c.oid
 WHERE n.nspname = 'public'
   AND (c.relname IN ('idx_board_posts_title_trgm', 'idx_board_posts_body_trgm')
        OR (i.indrelid = 'public.board_posts'::regclass AND c.relname LIKE '%\_trgm'))
 ORDER BY c.relname;
```

번호 순서대로 보고, 처음 맞는 경우를 따른다. 그 전에, (다)에 `on_table`이 `board_posts`가 아닌 행(다른 표의 인덱스, 또는 `relkind`가 `i`가 아닌 객체)이 있으면 번호와 상관없이 5번이다. V35은 그 이름을 지나간 뒤 끝의 확인에서 실패하고, 롤백 SQL도 그 객체를 건드리면 안 된다.

0. 표가 있는데 V33 기록이 없다: V33이 같은 배포에서 먼저 돈다. ADR 01 "배포 직전 확인"을 먼저 따르고, 그 절이 배포하라고 할 때만 아래로 내려온다. 두 기준(V33의 행 500건·1MB와 아래 4번)을 모두 만족해야 배포한다. 표가 이미 있고 V35 기록이 없으므로 3번(새 DB)이 아니라 4번(기존 표의 인덱스 상태와 크기 기준)으로 판정한다.
1. `pg_trgm` 행이 없다(확장을 쓸 수 없는 서버): 배포하지 않는다(5번). 행이 있고 `installed_version`이 비었는데 `can_create_extension`이 거짓이면, DB 관리 계정으로 `CREATE EXTENSION IF NOT EXISTS pg_trgm;`을 먼저 돌린 뒤 (가)부터 다시 본다. 확장이 있으면 V35의 `CREATE EXTENSION`은 권한 없이도 지나간다(일회용 컨테이너에서 확인).
2. V35 기록(`success = true`)이 있다: V35은 다시 돌지 않는다. 인덱스 둘의 `indexdef`가 위 정의와 같고 `indisvalid`가 참이면 배포한다. 아니면 5번이다.
3. `board_posts`가 없다: Flyway 기록 표가 없거나 V24 기록이 없으면 새 DB다. V24·V33·V35이 빈 표에 차례로 돈다. 배포한다. V24 기록이 있는데 표가 없으면 5번이다.
4. V24 기록이 `success = true`로 있고 V35 기록이 없다.
   - (다)가 빈 결과이고, 행 1,000건 이하, 표 1MB(1,048,576바이트, TOAST 포함) 이하: 배포한다.
   - 인덱스 둘이 위 정의와 같고 `indisvalid`가 참이다(V35이 커밋된 뒤 기록 전에 멈춘 DB, 또는 운영자가 미리 만든 DB): 크기와 관계없이 배포한다. V35은 지나가고 기록만 남는다. 지나갈 때 `SHARE` 락을 짧게 잡는다.
   - 그 밖(크기 초과, 인덱스 하나만 있음, 정의가 다름, `indisvalid`가 거짓): 5번이다.
5. 그 밖: 배포하지 않는다. 결과를 NSU-255 설계 세션(없으면 지휘 세션)에 넘긴다. 큰 표라면 db_timeouts/00 결정 4대로 운영자 psql 단계를 따로 설계한다. 출발점은 확장을 먼저 만들고 위 정의 그대로의 두 인덱스를 `CREATE INDEX CONCURRENTLY`로 만든 뒤 4번 둘째 경우로 다시 판정하는 것이다. 이 경로는 검증하지 않았다.

- 기준: 1만 행(표 8,984kB)에서 본문 인덱스가 0.66초였다. 1,000건·1MB는 그 10분의 1 아래라, 시연 RDS가 로컬보다 몇 배 느려도 10초에 넉넉히 들어간다. 행 수와 크기를 함께 본다(짧은 글이 많으면 행 수, 긴 글이 많으면 크기가 먼저 걸린다).
- 확인을 건너뛰어도 데이터는 바뀌지 않는다. 건너뛴 대가는 배포 실패(1·4·5번)다. 실패한 이미지가 재시작을 되풀이하면 그때마다 V35이 다시 돌아 쓰기를 최대 10초씩 막는다. 배포 담당이 이전 이미지로 롤백하면 멈춘다.
- 배포 뒤 확인: `SELECT show_trgm('공연장');`이 빈 배열이 아니다. 비었으면 DB 로케일이 한글 trigram을 만들지 못하는 것이다(측정의 로케일 행). 결과는 맞지만 한글 검색이 인덱스를 쓰지 못한다. 배포 기록에 남기고 NSU-255 설계 세션(없으면 지휘 세션)에 알린다. (가)의 `datlocprovider`가 `c`(libc)이고 `datctype`이 UTF-8 로케일(`C`·`POSIX`가 아님)이면 측정상 비지 않는다.
- 시연 배포 runbook §2.3 D9 행이 이 절을 가리킨다(이 PR이 더한다).
- 배포 전 조건(앱 밖): 이 PR의 이미지를 시연 서버에 올리기 전에, 시연 서버에 적용된 nginx 설정의 `/api/v1/board-posts` 경로에 `error_log /dev/null;`이 있는지 본다. 이 PR이 `demo.conf.template`에 그 블록을 더하므로, 서버의 nginx 설정을 이 PR의 템플릿으로 다시 만든 뒤에 이미지를 올린다(결정 11).

#### 롤백

- 1차는 앱만 이전 이미지로 되돌린다. Flyway 기본값(`ignoreMigrationPatterns=*:future`)이라 이전 앱은 V35이 적용된 DB로도 뜬다. 이전 앱은 검색을 하지 않는다. 작성·수정·삭제는 새 인덱스를 갱신할 뿐 결과가 같다. 다시 이 이미지로 돌아올 때 배포 직전 확인을 처음부터 한다(V35 기록이 있으면 2번).
- 화면이 `q`를 보내기 시작한 뒤(프론트 연결 뒤)에는 앱만 되돌리면 안 된다. 이전 앱은 `q`를 모르는 파라미터로 무시해, 검색 화면에 걸러지지 않은 목록을 `200`으로 준다. 응답 모양이 같아 화면은 구별하지 못한다. 그래서 그 뒤의 앱 롤백은 화면 번들을 검색 연결 전 번들로 먼저 되돌리고(demo_aws_setup 9-6), 그다음 앱을 되돌린다. 남는 틈은 받아들인 위험에 있다.
- 인덱스까지 지우는 것은 검색 API도 함께 뺄 때만 한다. 이 PR 밖의 새 PR로 하고 ADR 01 "롤백"의 규칙을 따른다. V35 파일은 지우지 않는다. 새 번호의 Flyway 파일로 지운다. psql로 직접 돌리지 않는다.
- 지우는 SQL(새 번호 파일의 본문, PR 설명에도 적는다):

  ```sql
  SET LOCAL transaction_timeout = 0;
  SET LOCAL transaction_timeout = '10s';
  SET LOCAL lock_timeout = '3s';
  -- 두 이름 가운데 있는 객체는 모두 V35 정의와 글자까지 같아야 지운다. 하나라도 다르면(다른 표, 같은 표의 다른 인덱스, 인덱스가 아닌 객체)
  -- 첫 DROP 전에 멈춘다
  DO $$
  BEGIN
      IF EXISTS (SELECT 1
                   FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                  WHERE n.nspname = 'public'
                    AND c.relname IN ('idx_board_posts_title_trgm', 'idx_board_posts_body_trgm')
                    AND pg_get_indexdef(c.oid) IS DISTINCT FROM CASE c.relname
                            WHEN 'idx_board_posts_title_trgm' THEN 'CREATE INDEX idx_board_posts_title_trgm ON public.board_posts USING gin (title gin_trgm_ops) WITH (fastupdate=off) WHERE (deleted_at IS NULL)'
                            ELSE 'CREATE INDEX idx_board_posts_body_trgm ON public.board_posts USING gin (body gin_trgm_ops) WITH (fastupdate=off) WHERE (deleted_at IS NULL)' END) THEN
          RAISE EXCEPTION 'trigram 인덱스 이름을 V35 정의와 다른 객체가 쓴다. 아무것도 지우지 않는다';
      END IF;
  END $$;
  DROP INDEX IF EXISTS public.idx_board_posts_title_trgm;
  DROP INDEX IF EXISTS public.idx_board_posts_body_trgm;
  ```

- `DROP INDEX`는 `ACCESS EXCLUSIVE`라 커밋까지 읽기도 막지만, 지우기만 해 짧다. 확장은 남긴다. 다른 객체가 쓰지 않고, 남겨도 해가 없다.
- 인덱스만 바뀌므로 잃는 데이터가 없다. V35이 배포 중에 실패하면 파일 전체가 되돌아가 V35 전 상태 그대로다.

#### 구현과 테스트 기준

- V35 파일: 위 스케치대로 `V35__add_board_post_search_indexes.sql`로 쓴다.
- 인덱스 정의 검사(`BoardPostSchemaIntegrationTest`): `board_posts`에서 이름이 `_trgm`으로 끝나는 인덱스의 집합이 둘이고, `indexdef`가 위 정의와 글자까지 같다. 테스트 DB에서 `show_trgm('공연장')`이 빈 배열이 아니다(이미지의 로케일이 바뀌면 실패한다).
- 마이그레이션 상한 규칙(`DatabaseTimeoutOrderTest`): V33 검사처럼 설명(`add_board_post_search_indexes`)으로 파일을 찾아, 첫 두 문장이 `transaction_timeout` 짝이고 값이 10초이며 `lock_timeout`이 3초인지 본다. 번호가 바뀌어도 테스트는 그대로다.
- 실행 계획 테스트(새 통합 테스트, 14 §10 "검색의 실행 계획"):
  - 데이터: `VACUUM board_posts` 뒤 3,000행 이하를 넣는다. 드문 3글자 이상 낱말이 든 글 수십 건, 흔한 낱말이 든 글 20% 안팎, 두 분류, 지운 글 10%다. 넣은 뒤 `ANALYZE board_posts`. 살아 있는 행이 `ANALYZE` 표본(3만 행)보다 적어 통계가 실행마다 같다.
  - 문장: 검색 `GET`이 실제로 보낸 SQL을 `StatementLog`로 받는다. `preferQueryMode=simple` 연결에서 `?`를 형을 붙인 `$n`으로 바꿔 `PREPARE`하고, `SET plan_cache_mode = force_custom_plan` 뒤 `EXPLAIN (FORMAT JSON) EXECUTE`로 값(패턴, 작성자 배열, 쪽 크기, cursor)을 넣어 본다.
  - 기준: 분류 없음·모집·자유와 첫 쪽·다음 쪽마다, 드문 검색어는 계획 안에 `BitmapOr`가 있고 그 아래에 `idx_board_posts_title_trgm`과 `idx_board_posts_body_trgm`의 `Bitmap Index Scan`이 있으며 `Seq Scan`이 없다. 흔한 검색어는 `Limit` 바로 아래가 그 분류의 목록 인덱스(분류 없음은 `idx_board_posts_latest`)의 `Index Scan`이고 `Sort`·`Bitmap` 노드가 없다.
  - 실패 확인: V35 없이 먼저 돌려 드문 검색어 기준이 실패하는 로그를 남긴다. 계획을 받지 못한 오류는 RED로 치지 않는다.
  - 한계: 인덱스 선택만 본다. 시간과 버퍼는 CI에서 보지 않는다. trigram이 없거나 적은 검색어(1~2글자, 기호만)의 모양은 기준에 넣지 않는다(한 번 읽기는 어느 계획이든 같고, 비용은 수명 상한이 묶는다).
- V35 끝의 정의 확인(`BoardPostSchemaIntegrationTest`): 트랜잭션 안에서 기존 본문 인덱스의 이름을 바꾸고, 다른 표에 `idx_board_posts_body_trgm` 이름의 인덱스를 둔 뒤 V35 파일 본문(머리의 `SET LOCAL` 포함)을 돌리면 예외로 실패한다. 끝에 되돌린다. 정의가 같은 테스트 DB에서는 같은 본문이 지나간다.
- 수명 상한(14 §10 "검색의 수명 상한"): 먼저 실패 로그를 남긴다. `DatabaseTimeoutRules.SET_CONFIG_FILES`에 `BoardPostStore`를 더한다.
- 검색어 테스트, 노출 비교, 작성자 이름, 한 시점, 문장 수, 로그, 문서: 14 §10의 검색 행들이다.
- 기존 테스트 고침: `BoardPostListQueryApiIntegrationTest`의 "모르는 파라미터는 통과한다" 예시 `q=검색어&sort=old`는 `q`가 이제 아는 파라미터라 `sort=old`처럼 모르는 이름만 남긴다. `BoardPostListValidationBorrowIntegrationTest`의 틀린 값에 `q=`와 101자 `q`를 더한다(연결을 빌리지 않고 `400`). #428이 이 테스트의 기준을 바꾸므로 나중에 머지하는 쪽이 둘을 합친다. `BoardPostLogArgumentsTest`는 위 "사용 예시"대로 넓힌다.
- 마이그레이션 검사: 구현 세션도 `supabase-postgres-best-practices`로 실제 파일을 보고, Postgres MCP를 다시 시도한다. 연결되지 않으면 N/A와 이유를 PR에 적는다.

#### 번호와 겹치는 PR

- 번호는 V35다. 2026-12-12 게시글 수정(#433)이 V34로 먼저 머지된 뒤, main의 가장 큰 번호 + 1로 정했다(지휘 세션). Flyway `outOfOrder`가 꺼져 있어 이 PR보다 늦게 머지되는 PR(#428·#420 등)이 번호를 옮긴다. 개발 중에는 임시 번호 V36을 썼다. 배포 직전 확인과 상한 규칙 테스트는 파일을 설명으로 찾으므로 번호와 무관하다.
- 겹치는 파일(2026-12-12 `gh pr list`와 worktree 기준). 모두 텍스트 충돌이고, 나중에 머지하는 쪽이 양쪽을 살린다.

| PR | 이 PR과 함께 고치는 것 | 합칠 때 볼 것 |
|---|---|---|
| #433(NSU-220 수정) | 14(머리말, §0, §7.2, 파일 끝의 §14), `BoardPostStore`·`BoardPosts`·컨트롤러, `BoardPostSchemaIntegrationTest`, `OpenApiDocsIntegrationTest` | 검색 문장이 #433의 SELECT 열(`edited_at`)을 함께 쓰고 검색 응답에 `editedAt`이 오는지(문장 비교 테스트). 14는 §13.4 뒤에 §14를 둔다. 2026-12-12 머지되어 이 브랜치에 합쳤다(검색 문장 6개가 `edited_at`을 함께 읽는다) |
| #428(NSU-167 탈퇴) | 14(§2·§6·§9), `OpenApiDocsIntegrationTest`, `BoardPostListValidationBorrowIntegrationTest` | 탈퇴하면 글이 지워진다. 검색 테스트의 "탈퇴한 작성자" 글은 `users.status`만 바꾼 데이터로 만든다 |
| #420 | `OpenApiDocsIntegrationTest`, `lombok-style-files.txt`, `DatabaseTimeoutOrderTest`, V34 | 상한 규칙 테스트에 두 파일의 검사를 함께 둔다 |
| #389 | `OpenApiDocsIntegrationTest`, `lombok-style-files.txt` | 목록 줄을 함께 둔다 |
| NSU-245 worktree | `BoardPostController`(멱등 키 형식 검사를 `global.web`으로 올린다) | 컨트롤러 충돌만 |

#### 검사한 것과 못 한 것

- `supabase-postgres-best-practices`로 검사했다. 부분 인덱스의 조건이 문장의 조건과 같다(query-partial-indexes). 부분 일치 검색에 맞는 인덱스 종류는 GIN이다(query-index-types). 작성자 조건은 V24 유니크 인덱스의 앞 열(`author_id`)을 쓴다(query-composite-indexes). 락을 쥐는 시간은 `transaction_timeout`과 배포 기준으로 묶었다(lock-short-transactions). 스킬이 권하는 `tsvector` 전문 검색은 한국어 부분 일치에 맞지 않아 뺐다(Rejected). pgjdbc의 서버 prepared statement는 트랜잭션 풀러가 없는 직접 연결이라 문제가 없고, 계획 문제는 결정 7이 다룬다(conn-prepared-statements).
- Context7(PostgreSQL 문서)로 pg_trgm을 확인했다. GIN·GiST가 `LIKE`·`ILIKE` 인덱스 검색을 지원하고, 패턴에서 trigram을 뽑지 못하면(1~2글자, 기호만) 인덱스를 쓰지 못하며, 신뢰 확장이다. 일회용 컨테이너에서 `pg_available_extension_versions`의 `trusted = true`도 봤다.
- 일회용 컨테이너(PostgreSQL 18.6)에서 확인한 것: 위 측정표, 3,000행의 48개 계획, `CREATE INDEX IF NOT EXISTS`가 이미 있는 인덱스에도 `ShareLock`을 잡는 것, DB에 CREATE 권한이 없는 역할도 이미 있는 `pg_trgm`의 `CREATE EXTENSION IF NOT EXISTS`는 지나가고 없는 확장은 권한 오류인 것, `EscapeCharacter`의 이스케이프 순서(spring-data-jpa 4.1.3 바이트코드).
- 못 한 것: 시연 RDS의 로케일·확장 권한·속도(배포 직전 확인과 배포 뒤 확인이 본다), 캐시가 빈 상태의 시간, GiST와 pg_bigm의 측정, 100만 행 규모.
- Postgres MCP(`postgres_readonly`)는 연결되지 않았다(CONNECT_TIMEOUT). 로컬 개발 DB 대신 일회용 컨테이너로 확인했다.
- 문서 정합성 검사(2026-12-12, 내부·상위 결정·관련 PR 세 축)의 지적을 반영했다: 타입 스케치의 트랜잭션 위치, 로그 인자 검사 범위, nginx 오류 로그의 틈(결정 11), #433의 SELECT 열과 #428의 탈퇴 처리, 겹치는 PR 표, SSOT와의 관계, 한도 근거, ADR 01의 남은 문장. 14 머리말의 SSOT 리비전 표기(v1.31)는 이 PR의 범위 밖이고 #433이 v1.33으로 고친다.
- `api-and-interface-design`로 계약과 타입 스케치를 검토했다. 반영한 것: 영문 밖 문자의 대소문자 처리는 DB 로케일에 달려 계약에서 뺐다(관찰되는 동작이 약속이 되지 않게). OpenAPI 설명에 "앞뒤 공백을 지운 뒤"를 넣었다(스키마의 `minLength`만으로는 공백만 든 값이 통과해 보인다). 그대로 둔 것: 파라미터 이름 `q`(이 저장소에 검색 파라미터 선례가 없고 흔한 이름이다), `list`의 문자열 인자 넷(유일한 호출자가 컨트롤러이고, 분류와 검색어를 바꿔 넘기면 분류가 `400`이 되어 "검색과 목록" 테스트가 잡는다. 인자 객체는 공개 타입을 하나 늘린다), 응답 모양(목록과 같아 조건마다 모양이 달라지지 않는다), 오류 형식(00 §8의 두 형식 그대로).

### 설계 리뷰 기록

- grill cycle `20261212T053131Z-1ea2815d` 1회차(Codex, needs-attention, 6건). 모두 고쳤다.
  1. 같은 이름의 다른 객체: V35 끝에 정의 확인 `DO` 블록, 배포 직전 확인 (다)를 `public` 전체에서 찾기, 롤백 SQL에 같은 확인. `IF NOT EXISTS`가 지나가는 경우 전체(다른 표, 다른 정의, 무효)를 한 장치로 막는다.
  2. 앱만 롤백하면 검색이 전체 목록으로 보임: 롤백 순서(화면 번들 먼저)와 받아들인 위험.
  3. 문장마다 10초로는 요청 전체를 묶지 못함: 결정 7에 검색 트랜잭션의 `transaction_timeout` 10초를 더했다(설계 결정 변경).
  4. 3글자 이상이어도 trigram이 없음: 비용을 글자 수가 아니라 trigram으로 나눠 다시 쓰고 측정했다. 길이 하한으로 막지 않고 수명 상한으로 묶는다.
  5. 짝 없는 서로게이트는 HTTP로 보낼 수 없음: 단위 테스트로 옮기고, HTTP는 UTF-8이 아닌 바이트의 `ProblemDetail` `400`을 본다.
  6. OpenAPI `maxLength`가 공백 붙은 100자를 막음: `maxLength`를 뺐다.
- 2회차(전체 재리뷰, Codex, needs-attention, 4건). 모두 고쳤다.
  1. 물려받은 `transaction_timeout`이 10초보다 길면 모든 검색이 `500`: 끄고 다시 거는 짝으로 바꿔 그 길을 없앴다(결정 7). 배포 확인 단계를 더하지 않았다.
  2. 타이머가 연결 대여부터가 아님: 보장 범위(둘째 문장부터 커밋까지)를 결정 7과 14 §13.4에 적고, 첫 문장과 둘째 문장 사이에 앱 코드를 두지 않는다. 테스트는 물려받은 30초 연결에서도 10초에 끊기는지 본다.
  3. 롤백이 같은 표의 다른 인덱스를 지울 수 있음: 1회차 1번과 같은 종류다. 사례 하나를 고치지 않고 장치를 일반화했다. 두 인덱스는 정의 문자열 두 개로만 식별하고, V35 끝·배포 직전 확인·롤백 SQL이 모두 그 문자열로 판정한다(결정 6). 롤백은 `public.`을 붙여 지운다.
  4. 순차 읽기는 지운 글까지 읽음: 비용을 표 전체 순차 읽기로 다시 쓰고, 다시 볼 조건을 `pg_table_size`로 바꿨다.
- 3회차(확인, Codex, needs-attention, 1건): 상한의 끝점이 "커밋까지"로 부정확했다. 결정 7, "읽기 비용과 감지", Consequences, 14 §13.4를 "`COMMIT` 처리 시작까지"로 맞췄다(V33 설명과 같다).

## 사용 예시와 타입 스케치

```java
// global.text (새 파일). 이스케이프한 LIKE 패턴만 담는다
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class LikePattern {
    private final String value; // 검색어 "100%_a" → "%100\%\_a%"

    public static LikePattern containing(String text) {
        return new LikePattern("%" + EscapeCharacter.DEFAULT.escape(text) + "%");
    }
}

// board.application. rawQuery가 null이면 지금 목록과 같다
// 400 VALIDATION_ERROR: size·cursor·category·q. 검사는 지금처럼 트랜잭션 밖에서 먼저 한다(틀린 값의 400이 연결을 빌리지 않는다).
// 맞으면 readOnlySnapshot()(읽기 전용 REPEATABLE READ) 안에서 물려받은 수명 끄기 → 수명 10초·계획 설정 → 작성자 후보 → 글 → 표시 이름 순으로 읽는다
public BoardPostSlice list(UUID callerId, @Nullable String rawCursor, @Nullable String rawSize,
        @Nullable String rawCategory, @Nullable String rawQuery);

// community.author. 표시 이름(14 §4.1)이 패턴에 맞는 작성자. 탈퇴·프로필 없음은 빠진다
@Transactional(propagation = Propagation.MANDATORY)
public Set<UUID> idsNamedLike(LikePattern pattern);

// artist.profile.ArtistProfiles: 활동명이 맞는 사용자 id
public List<UUID> idsWithNameLike(LikePattern pattern);

// partner.profile.application.EventPartnerProfiles: 표시 이름(소속이 있으면 소속)이 맞는 사용자 id
public List<UUID> idsWithDisplayNameLike(LikePattern pattern);
```

```sql
-- 검색 트랜잭션의 첫 두 문장(검색어가 있을 때만). 사이에 앱 코드가 없다. :zero = '0', :limit = '10000ms'
-- 1) 물려받은 타이머를 끈다. PostgreSQL은 도는 타이머를 새 값으로 줄이지 않는다
SELECT set_config('transaction_timeout', :zero, true);
-- 2) 이때부터 COMMIT 처리 시작까지 10초. 계획 설정도 함께 건다
SELECT set_config('transaction_timeout', :limit, true), set_config('plan_cache_mode', 'force_custom_plan', true);

-- 분류 없음, 첫 쪽. 목록 문장에 조건 하나를 더한다(분류·다음 쪽도 같다)
SELECT id, author_id, category, title, body, created_at
FROM board_posts
WHERE deleted_at IS NULL
  AND (title ILIKE :pattern OR body ILIKE :pattern OR author_id = ANY(:authorIds))
ORDER BY created_at DESC, id DESC
LIMIT :limit;

-- 프로필(각 모듈 안)
SELECT user_id FROM artist_profiles WHERE name ILIKE :pattern;
SELECT user_id, organization, name ILIKE :pattern AS name_hit, organization ILIKE :pattern AS organization_hit
FROM event_partner_profiles
WHERE name ILIKE :pattern OR organization ILIKE :pattern;
```

- 컨트롤러는 `cursor`·`size`·`category`를 지금처럼 받고, 쿼리 전체를 `@Parameter(hidden = true) @RequestParam MultiValueMap<String, String>`으로 함께 받아 `q`의 값이 둘 이상이면 `400 VALIDATION_ERROR`를 던진다. 값이 하나면 서비스에 넘긴다.
- 문서 보정(00 §10.1): 메서드에 `@Parameter(name = "q", in = ParameterIn.QUERY, description = "검색어. 앞뒤 공백을 지운 뒤 1~100자(14 §13.4)", schema = @Schema(types = "string", minLength = 1))`를 단다. `maxLength`는 두지 않는다. 스키마의 길이는 공백을 지우기 전 값에 걸려, 서버가 받는 "100자 + 앞뒤 공백"을 스키마를 검사하는 클라이언트가 막는다. 목록 `400`의 설명에 `q`를 더한다.
- 검색어 검사는 `PostDraft`의 제목 검사(제어 문자·줄 구분자 거절, `UserText.required(raw, 100)`)를 같은 패키지에서 다시 쓴다.
- 작성자 후보가 1만 명을 넘으면 `CommunityAuthors`가 `log.warn("게시글 검색의 작성자 후보가 많다: {}명", candidateCount)`를 남긴다. 검색어와 이름은 넣지 않는다. 로그 인자 검사(`BoardPostLogArgumentsTest`)를 `community.author` 패키지로 넓히고, 허용 인자에 `candidateCount`를 더한다.

## 함께 바뀌는 코드와 문서

모두 김동엽이 만든 파일이다(2026-12-12 `git log --diff-filter=A`로 확인). `UserRepository`는 쓰기만 하고 고치지 않는다.

| 파일 | 바꾸는 것 |
|---|---|
| `V35__add_board_post_search_indexes.sql`(새 파일) | 확장과 인덱스 둘 |
| `global/text/LikePattern.java`(새 파일) | 이스케이프한 패턴. `lombok-style-files.txt`에 더한다 |
| `BoardPostController` | `q` 읽기, 반복 검사, 문서 보정 |
| `BoardPosts`, `BoardPostStore`, `PostDraft` | `list`의 `rawQuery`, 계획 설정과 수명 상한(`set_config`), 검색 문장 6개, 제목 검사 재사용 |
| `CommunityAuthors` | `idsNamedLike`, `@Slf4j` |
| `ArtistProfiles`·`ArtistProfileTable` | `idsWithNameLike`. "다른 모듈에 여는 유일한 메서드" 주석을 고친다 |
| `EventPartnerProfiles`·`EventPartnerProfileRepository` | `idsWithDisplayNameLike`, 표시 규칙을 한 메서드로 |
| 테스트 | `BoardPostSchemaIntegrationTest`, `DatabaseTimeoutOrderTest`, `BoardPostListQueryApiIntegrationTest`, `BoardPostListValidationBorrowIntegrationTest`, `BoardPostLogArgumentsTest`, `OpenApiDocsIntegrationTest`, `DatabaseTimeoutRules`(`SET_CONFIG_FILES`), 새 검색 통합 테스트·실행 계획 테스트·Tomcat 로그 테스트. `PublicSurfaceTest`는 바꾸지 않고 통과해야 한다 |
| 14 게시판 API | 머리말, §0, §7.1, §7.2, §10의 검색 행, §13.1의 `q` 행과 한 줄, §13.4 |
| ADR board_posts/01 | 결정 6, 함께 할 일의 검색 행, Excluded의 검색 행에 이 ADR을 가리키는 한 줄 |

## Consequences

- 목록 API가 `q`를 받는다. 추가라 연결한 화면이 깨지지 않는다. 지금 `q`를 보내던 클라이언트는 없다(화면은 서버에 검색어를 보내지 않는다).
- 작성·수정·삭제마다 GIN 둘을 갱신한다(쓰기 한 건 약 1ms 안팎). 디스크는 10만 행에서 약 120~145MB 는다.
- 공개 타입은 `global.text.LikePattern` 하나가 는다. board·community의 공개 타입은 그대로다.
- V35을 담은 앱을 시연 서버에 배포하기 전에 대상 DB에서 "배포 직전 확인"을 한다. runbook에 반영되거나 배포 담당이 이 절을 따르기로 PR에 답하기 전에는 머지하지 않는다(PR 설명 "머지 전 필수").
- 이 PR의 이미지를 시연 서버에 올리기 전에 서버의 nginx 설정을 이 PR의 템플릿(`/api/v1/board-posts`의 `error_log /dev/null;`)으로 다시 만들어야 한다(결정 11, PR 설명에 적는다).

받아들인 위험:

- trigram이 없거나 적은 드문 검색어(1~2글자, 기호만, 한 글자 낱말만)는 쪽마다 표 전체(지운 글 포함)를 한 번 순차로 읽는다(10.2만 행·90MB에서 약 0.4~0.65초). 검색 한 건은 수명 상한을 거는 문장부터 `COMMIT` 처리 시작까지 10초 안에 끝나거나 `500`이다. 다시 볼 조건이 있다("읽기 비용과 감지").
- 프론트 연결 뒤 앱을 롤백하는 동안, 새로 고치지 않은 화면에서 검색하면 걸러지지 않은 목록이 보일 수 있다("롤백"의 순서를 지켜도 열린 화면은 남는다). 막으려면 응답에 검색 적용 표시를 더해야 하는데, 롤백 몇 분 동안만 쓰는 필드를 계약에 계속 두는 것이다. 보이는 글은 목록과 같은 글이라 새로 드러나는 정보가 없다. 받아들인다.
- 수명 상한(10초)을 넘은 검색은 DB가 그 연결을 끊는다. 풀이 새 연결로 바꾼다(곡 업로드와 같다).
- 흔한 검색어가 오래된 글에만 있으면 최신순 인덱스를 거의 끝까지 읽는다. 재지 않았다.
- 검색에 요청 한도가 없다. 같은 비싼 검색을 연달아 보내면 DB 연결을 그만큼 쓴다. 신호와 다시 볼 조건은 목록과 같다.
- 관련도 순서가 없다. 맞는 글은 최신순이고, 제목에 맞은 글과 본문에만 맞은 글을 구별하지 않는다.
- 제목 끝과 본문 앞에 걸친 문자열은 찾지 못한다. 지금 화면(이어 붙인 문자열)과 다르다. 프론트 요청에 적는다.
- 조합형·완성형처럼 유니코드 정규화가 다른 글자는 서로 맞지 않는다(Excluded).
- DB 로케일이 한글 trigram을 만들지 못하면 한글 검색이 인덱스 없이 돈다. 결과는 같다. 배포 뒤 확인이 본다.
- 서버의 nginx 설정을 이 PR의 템플릿으로 다시 만들기 전에는, 앱이 502·504를 낸 게시판 목록 요청의 검색어가 nginx 오류 로그에 남을 수 있다(결정 11). 행사 찾기(15) 같은 다른 쿼리 `GET`과 같은 틈이다.

함께 할 일(지휘 세션이 Linear·Slack에 올린다):

| 대상 | 할 일 |
|---|---|
| 구현 세션 | "구현과 테스트 기준"과 14 §10의 검색 행대로 만든다. 실행 계획 테스트와 상한 규칙 테스트는 먼저 실패 로그를 남긴다. PR 설명에 롤백 SQL과 배포 직전 확인, "머지 전 필수"를 적는다 |
| 강석윤 님(배포) 또는 사용자 결정 | (1) 시연 배포 runbook §2.3에 V35의 배포 직전 확인 행(D7과 같은 모양, 이 ADR "배포 직전 확인"과 "배포 뒤 확인"을 가리킨다)이 필요하다. (2) nginx 설정(`backend/deploy/nginx/demo.conf.template`)에서 게시판 목록 경로(`/api/v1/board-posts`)의 오류 로그를 `/dev/null`로 보내야 검색어가 오류 로그에 남지 않는다(결정 11, ADR logging/00의 OAuth 콜백과 같은 방식). 둘 다 강석윤 님이 만든 파일이다. 2026-12-12 사용자와 강석윤 님의 합의(12-15까지, 설계 결정이 필요 없는 작은 수정은 우리 PR에서 직접 고친다)와 사용자 승인에 따라 이 PR이 (1) D9 행(롤백 순서 포함)과 (2) nginx 블록(과 `nginx-proxy-test.sh`의 기대 개수)을 고친다. PR 설명의 특이사항에 "다른 사람 파일 수정"으로 적는다. 서버의 nginx 설정을 다시 만드는 것은 배포 때 한다("배포 직전 확인") |
| 프론트(이성범 님) | 연결 요청 초안은 `nsu-command/work/design-nsu-255/frontend-request.md`에 있다. 이 PR이 머지 준비가 되면 지휘 세션이 `#dev`에 올린다 |

## Excluded

| 뺀 것 | 이유 | 다시 볼 때 |
|---|---|---|
| 관련도 순서, 강조 표시, 검색 결과 수 | 화면에 없다. 결과 수는 cursor 방식에서 주지 않는다(00 §5.1) | 화면 요구가 생기면 |
| 여러 낱말을 따로 찾기(띄어 쓴 낱말이 모두 든 글) | 지금 화면은 검색어를 한 덩어리로 찾는다 | 화면 요구가 생기면 |
| 3글자(또는 2글자) 하한, 기호만 든 검색어 거절 | 한국어 두 글자 낱말을 못 찾는다. 비싼 검색어는 기호만이 아니라 한 글자 낱말만 든 것(`a-b`)과 1~2글자에도 있어, 하나를 막아도 최악 비용이 바뀌지 않는다("1~2글자 검색어"). 비용은 수명 상한으로 묶는다 | - |
| pg_bigm, 직접 만든 2-gram 인덱스 | 이미지·RDS에 없다. 지금 규모에서 필요 없다 | "읽기 비용과 감지"의 다시 볼 조건 |
| pg_trgm GiST | 검색이 쓰기보다 많은 화면이라 GIN을 골랐다 | - |
| 프로필 이름의 trigram 인덱스 | 프로필은 계정 수만큼이고 이름이 짧다(10만 프로필 20~40ms) | 작성자 후보 경고 로그가 보이면 |
| 유니코드 정규화(NFC)와 전각·반각 맞춤 | 저장하는 제목·본문도 정규화하지 않는다. 검색어만 바꾸면 고쳐지지 않는다 | 맞지 않는다는 제보가 오면 |
| 외부 검색 엔진(OpenSearch 등) | 운영 부담에 비해 규모가 작다 | 글이 수십만 건을 넘으면 |
| 검색 전용 엔드포인트 | "목록에 `q`를 더하는 것" | - |
| 검색 요청 한도 | 외부 비용이 없고 기록을 쓰지 않는 `GET`이다(ADR user_request_limit/00) | "읽기 비용과 감지"의 다시 볼 조건 |
| 최근 검색어·인기 검색어 저장 | 화면에 없다. 검색어는 개인정보를 담을 수 있다 | - |
| 외부 공개 API(`public-api-scout`) | 외부 데이터·서비스가 필요 없는 기능이다 | - |

## Reused

| 쓴 것 | 쓰는 곳 |
|---|---|
| 목록 문장·cursor·쪽 크기·정렬(ADR 01) | 검색 문장은 목록 문장에 조건 하나를 더한 것이다 |
| V24 `idx_board_posts_latest`, V33 분류 부분 인덱스 | 흔한 검색어의 최신순 읽기 |
| V24 `uk_board_posts_author_idempotency_key`(`author_id`가 앞 열) | 작성자 조건의 비트맵 |
| `UserText.required`와 `PostDraft`의 제목 검사 | 검색어 정리·검사 |
| `CommunityAuthors`의 `ids` 규칙, `EventPartnerProfiles`의 표시 규칙, `UserRepository.findAllByIdIn` | 작성자 이름 찾기 |
| Spring Data JPA `EscapeCharacter` | LIKE 이스케이프 |
| 15의 `EventSearchParameters` 방식(쿼리를 `MultiValueMap`으로 읽기) | 반복 `q` 거절 |
| V33의 머리 세 줄(`transaction_timeout` 짝, `lock_timeout`), V1·V13의 `CREATE EXTENSION IF NOT EXISTS` | V35 |
| ADR 01 "배포 직전 확인"·"롤백"의 방식 | V35의 배포 직전 확인과 롤백 |
| `BoardPostListPlanIntegrationTest`의 방식(`StatementLog` → simple query 연결의 `EXPLAIN`) | 검색 실행 계획 테스트 |
| `LogPrivacyTomcatIntegrationTest`, `StatementCountingConfiguration` | 검색어 로그 검사, 문장 수 검사 |

- 새로 만든 것은 `LikePattern` 하나다. main 코드에 사용자 입력으로 만든 `LIKE` 패턴이 없고(grep. `EventSearchRepository`의 `region_code LIKE`는 서버가 검사한 지역 코드 값이다), 이스케이프는 `EscapeCharacter`를 쓴다. 프로필 모듈이 날 검색어를 받지 않게 하는 타입이 따로 없어 만든다.

## Rejected Alternatives

- **검색 전용 엔드포인트**: 위 "목록에 `q`를 더하는 것". 같은 규칙을 두 곳에 둔다.
- **인덱스 없이 `ILIKE`만**: 위 "선택지 비교"의 B. 드문 검색어마다 글 수에 비례한다.
- **`tsvector` 전문 검색**: PostgreSQL에 한국어 사전이 없다. `simple` 설정은 띄어쓰기 단위로 나눠 "공연장에서" 안의 "공연"을 찾지 못한다. 화면은 부분 일치다.
- **제목·본문을 합친 인덱스 하나(`title || E'\n' || body`)**: 검색어에 줄바꿈이 없어 결과는 같고 인덱스가 하나로 준다. 다만 쿼리의 식이 인덱스 식과 글자까지 같아야 하고, 검색어 규칙이 줄바꿈을 허용하도록 바뀌면 두 칸에 걸친 일치가 조용히 생긴다. 제목 인덱스는 본문의 약 10분의 1이라 아끼는 것이 작다.
- **generic plan 그대로**: 위 "실행 계획"의 B. 드문 검색어 524ms.
- **board SQL에서 프로필 조인**: 위 "작성자 이름"의 B. 표시 규칙이 두 곳이 된다.
- **마이그레이션 안의 크기 검사(DO 블록으로 큰 표면 실패)**: 막는 결과(배포 실패)가 `transaction_timeout`과 같고, 기준이 적용된 파일에 굳어 바꾸려면 새 번호가 필요하다. 배포 직전 확인으로 둔다. V35 끝의 정의 확인 `DO` 블록은 이것과 다르다. 표 크기와 무관하고, 정의가 같은 DB에서는 늘 지나간다.
- **응답에 검색 적용 표시(예: 받은 `q`를 돌려줌)**: 앱 롤백 중 열린 화면의 틈만 막는다. 롤백 몇 분을 위해 필드를 계약에 계속 두고, 보이는 글은 목록과 같다. 롤백 순서로 둔다.
- **물려받은 값이 0일 때만 걸고 길면 `500`(`MusicTransactions.limitLifetime` 방식)**: 물려받은 값이 10초보다 긴 DB에서는 배포와 목록은 정상인데 검색만 모두 `500`이 된다. 끄고 다시 거는 짝(V33)은 그런 길이 없다.
- **요청 전체 상한을 두지 않고 문장마다 10초만**: 문장 여러 개의 합이 10초를 넘어도 `200`이 될 수 있어 "검색 한 건 10초"가 성립하지 않는다(설계 리뷰 지적).
