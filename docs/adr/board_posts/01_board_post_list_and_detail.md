# ADR: 자유게시판 게시글 목록과 상세

- 상태: **Proposed** (PR 리뷰에서 확정)
- 결정일: **2026-12-10** (NSU-59 설계 세션, 김동엽). Linear priority가 Medium이라 pstack architect는 돌리지 않았다. 열린 구조 축이 없다(목록 모양·인덱스·오류 코드를 [ADR board_posts/00](./00_board_post_create.md)이 미리 정했다)
- 관련: [14 게시판 API](../../api/14_board_posts.md) §1·§2·§4·§7·§9·§10·§12·§13, [00 공통 규칙 §3·§4·§5.1·§10.1](../../api/00_conventions.md), [10 행사 댓글 API §2·§4.1·§5](../../api/10_event_comments.md), [05 EVENT_PARTNER 프로필 API §0](../../api/05_event_partner_profile.md), [09 아티스트 프로필 API §0](../../api/09_artist_profile.md), [ADR board_posts/00](./00_board_post_create.md), [ADR event_comments/00 "목록 모양과 cursor"·결정 5](../event_comments/00_public_event_comments.md), SSOT `BOARD-141`(v1.17.1 최종 승인), NSU-59, NSU-52, NSU-220, NSU-133, NSU-165
- 선행 PR: 없다. 작성·삭제(NSU-52, #367)와 `board_posts`(V24)는 이미 main에 있다(2026-12-10 `d6bab647` 기준)

---

## Decision

로그인한 사용자가 자유게시판의 글 목록과 글 하나를 읽는 API 두 개를 더한다. 작성 `201`에는 상세 경로를 가리키는 `Location`을 더한다. 새 테이블·인덱스·오류 코드는 없다.

1. **범위**: 목록(`GET /api/v1/board-posts`), 상세(`GET /api/v1/board-posts/{postId}`), 작성 `201`의 `Location: /api/v1/board-posts/{id}`(14 §1 36행이 예고한 것)다. 수정·신고는 NSU-220, 관리자 삭제는 관리 후속 이슈다.
2. **읽기 자격**: 로그인한 모든 사용자다(ARTIST, EVENT_PARTNER). 실명 본인확인을 하지 않은 ARTIST, 정지된 사용자도 읽는다. 호출자의 계정 상태와 프로필은 보지 않는다(댓글 목록 10 §2와 같다). 탈퇴한 계정은 NSU-167 뒤 인증 단계에서 `401`이다(ADR authentication/02 D3, 14 §2). 토큰이 없으면 `401 AUTHENTICATION_REQUIRED`다. `SecurityConfig`의 `anyRequest().authenticated()`가 이미 그렇게 막으므로 보안 설정은 바꾸지 않는다.
3. **목록 방식**: cursor 방식(00 §5.1)이다. `cursor`(선택), `size`(선택, 기본 20, 1~100), `category`(선택, `RECRUITMENT`·`FREE`)를 받는다. 응답은 `{items, nextCursor}`이고 전체 수는 주지 않는다. 정렬은 저장한 작성 시각(마이크로초) 내림차순, 같으면 `id` 내림차순이다. 지운 글은 빠진다. 같은 이름의 쿼리 파라미터를 두 번 이상 보내면 `400 VALIDATION_ERROR`다. 서버가 어느 값을 쓸지 고르지 않아, 화면이 프레임워크의 우연한 동작(값 합치기·첫 값 고르기)에 기대지 않게 한다.
4. **목록 항목의 모양**: 14 §4의 게시글 모양을 그대로 쓴다. 본문도 전부 준다. 14 §4가 "NSU-59의 목록·상세도 이 모양을 쓴다"고 정했고, 같은 필드가 응답마다 다른 뜻(잘린 본문)을 갖지 않게 하기 위해서다. `isMine`은 항목마다 호출자 기준이다.
5. **상세**: 14 §4 모양 하나를 준다. 경로 형식이 틀리면 `400 INVALID_BOARD_POST_ID`, 글이 없거나 지웠으면 `404 BOARD_POST_NOT_FOUND`다. 작성자 자신이 지운 글도 `404`다(14 §6 "지운 글은 목록·상세에 나오지 않는다").
6. **검색**: 서버 검색(제목·본문·작성자)은 넣지 않는다. AC와 `BOARD-141`의 최소 기능(등록, 목록 조회, 상세 조회)에 없고, 한국어 부분 검색에 맞는 인덱스는 Flyway 마이그레이션이 필요하다. 나중에 쿼리 파라미터를 더하는 것은 breaking change가 아니다.
7. **같은 시점 읽기**: 목록과 상세는 각각 읽기 전용 `REPEATABLE READ` 트랜잭션 하나에서 글과 작성자 표시 이름을 읽는다(댓글 목록, event_comments/00 결정 5와 같다). 작성자 이름은 한 쪽에 한 번 `CommunityAuthors.displayOf`로 모아 읽는다. 그래서 쪽 하나의 SQL 문장 수는 작성자 수와 관계없이 일정하다.
8. **요청 한도**: 목록과 상세는 계정별 요청 한도를 쓰지 않는다(댓글의 두 목록과 같다, 10 §7.1). 읽기는 데이터를 만들지 않는다.
9. **인덱스**: V24의 부분 인덱스 두 개(`idx_board_posts_latest`, `idx_board_posts_category_latest`)를 그대로 쓴다. 분류가 있을 때와 없을 때 SQL 문장을 따로 둔다. `(:category IS NULL OR category = :category)` 한 문장은 generic plan에서 분류 인덱스를 고르지 못할 수 있기 때문이다. 마이그레이션은 없다.
10. **모듈 경계**: `board.application`의 공개 타입에 목록 한 쪽(`BoardPostSlice`)을 더해 여섯이 된다. cursor와 쪽 크기 파싱은 댓글의 package-private 코드(`CommentCursor`, `PageSize`)와 같은 규칙의 사본을 `board.application` 안에 package-private로 둔다(아래 "cursor 코드를 두는 곳").
11. **오류 코드**: 새 코드는 없다. `VALIDATION_ERROR`(쿼리 값), `INVALID_BOARD_POST_ID`, `BOARD_POST_NOT_FOUND`를 다시 쓴다(ADR board_posts/00 결정 10).
12. **공개 조건**: 다른 회원에게 작성자 표시 이름이 보이는 것은 이 API부터다. 개인정보처리방침(NSU-133, NSU-165)에 이 표시를 넣는 일은 머지 조건이 아니라 실사용자에게 열기 전의 조건이다(14 §9). 댓글(10 §12)도 같은 조건으로 머지됐다.

## Context

- SSOT `BOARD-141`(v1.1, 2026-09-17 Slack 회의 결정)의 최소 기능은 "자유 모집 게시글 등록, 게시글 목록 조회, 게시글 상세 조회"다. 정렬, 분류 필터, 검색, 페이지 방식은 정하지 않았다.
- NSU-59의 AC는 "게시글 목록과 상세 내용을 조회할 수 있다" 한 줄이다.
- NSU-52(#367)가 작성·삭제와 테이블을 만들며 NSU-59 몫을 미리 정했다.
  - 14 §4: 목록·상세도 게시글 모양(§4)을 쓴다. 응답에는 필드가 더해질 수 있지만 있던 필드의 뜻은 바뀌지 않는다.
  - 14 §6(215행): 지운 글은 목록·상세에 나오지 않는다.
  - 14 §1(36행): 상세 API를 만들 때 작성 `201`에 `Location`을 더한다. 헤더를 더하는 것이라 연결한 화면은 바뀌지 않는다.
  - V24: `created_at`을 마이크로초로 저장하고("NSU-59 cursor와 같은 값"), 지운 글을 뺀 최신순 부분 인덱스 두 개를 만들었다(keyset).
  - ADR board_posts/00 "V24 DDL 스케치": 20만 행에서 두 인덱스의 계획을 확인했고, NSU-59가 실제 쿼리로 다시 확인하라고 적었다.
- 프론트에는 서버에 연결하지 않은 체험 화면(`frontend/src/features/board/`, 경로 `/board`)이 있다.
  - 목록은 분류 탭(전체·모집·자유), 검색칸(제목·본문·작성자), 제목·작성자·날짜를 보인다. 목록에 본문은 보이지 않는다.
  - 상세는 분류, 제목, 작성자, 날짜, 본문, 본인 글의 수정·삭제를 보인다.
  - 글은 브라우저에만 있고, 남의 글은 "샘플 게시글"이다.
- 댓글 목록(10 §5, NSU-128)이 같은 종류의 목록을 cursor 방식으로 먼저 만들었다. 00 §5.1은 이 방식을 "항목이 많아 깊은 페이지가 생기는 목록, 무한 스크롤로 넘기는 목록"에 쓰게 한다.

## Rationale

### 목록 방식

| 관점 | 채택: cursor(00 §5.1) | offset(00 §5, `page`·`size`·`totalElements`) |
|---|---|---|
| 정확성 | 넘기는 사이에 새 글이 앞에 들어오거나 글이 지워져도 다음 쪽이 밀리거나 겹치지 않는다 | 새 글이 앞에 들어오면 다음 쪽에 같은 글이 다시 보이고, 지우면 한 글을 건너뛴다. 게시판은 새 글이 계속 앞에 들어온다 |
| 보안 | 차이 없음 | 차이 없음 |
| 성능 | 깊은 쪽도 인덱스에서 위치를 바로 찾는다(V24 계획: 다음 쪽 `Index Cond: ROW(created_at, id) < ROW($1, $2)`). 쪽마다 문장 수가 같다 | 깊은 쪽일수록 건너뛰는 행을 모두 읽는다. 전체 수를 세는 `count(*)`가 쪽마다 한 번 더 돈다 |
| 메모리 | 차이 없음 | 차이 없음 |
| 확장성 | 글 수가 늘어도 쪽 하나의 비용이 같다 | 글 수에 비례해 뒤쪽 쪽과 전체 수 계산이 느려진다 |
| 운영 부담 | 댓글과 같은 규칙이라 운영 지식이 하나다 | 차이 없음 |
| 사용자 경험 | "더 보기"·무한 스크롤에 맞는다. 전체 쪽 수와 특정 쪽 이동은 없다 | 쪽 번호로 이동할 수 있다. 지금 화면은 쪽 번호가 없다 |
| 구현량 | 댓글 코드의 규칙을 그대로 쓴다 | 쿼리 두 개(목록, 수)와 새 응답 모양 |

- V24와 ADR board_posts/00이 이미 keyset을 전제로 인덱스와 시각 정밀도를 정했다. offset으로 바꾸면 그 결정과 어긋난다.

### 목록 항목에 본문을 주는 것

| 관점 | 채택: 14 §4 모양 그대로(본문 전부) | 목록에서는 본문을 잘라 준다(같은 `body` 키) | 목록 전용 모양(본문 없음) |
|---|---|---|---|
| 정확성 | 같은 키가 목록과 상세에서 같은 값이다 | `body`가 목록에서는 일부, 상세에서는 전부라 뜻이 둘이다. 14 §4 "있던 필드의 뜻은 바꾸지 않는다"와 어긋난다 | 14 §4의 "목록·상세도 이 모양을 쓴다"를 바꾼다(문서 변경) |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 본문이 긴 글은 TOAST에서 더 읽는다. 쪽 20개는 작다 | 잘라도 DB는 본문을 읽는다(서버에서 자르면) | 본문을 읽지 않는다 |
| 메모리 | 최악 쪽 크기(아래)를 받아들인다 | 쪽 크기가 작다 | 쪽 크기가 가장 작다 |
| 확장성 | 쪽 크기가 `size`로 묶인다 | 차이 없음 | 차이 없음 |
| 운영 부담 | 응답 모양이 하나라 문서·테스트가 하나다 | 자르는 길이 규칙을 하나 더 관리한다 | 응답 모양이 둘이다 |
| 사용자 경험 | 목록에서 상세로 갈 때 받은 값을 바로 보여 줄 수 있다(다시 부르지 않아도 된다) | 상세에서 다시 불러야 전부 보인다 | 상세에서 다시 불러야 본문이 보인다 |
| 구현량 | 가장 작다(작성 응답 DTO를 다시 쓴다) | 자르는 규칙과 테스트 | 새 DTO와 문서 |

- 크기 추정: 본문 3000자(코드포인트)는 UTF-8로 한글 약 9KB, 4바이트 이모지면 12KB다. 쪽 크기 20(기본)의 최악은 약 250KB, 100(최대)의 최악은 약 1.25MB다. 보통 글은 수백 자라 기본 쪽이 수십 KB다. 쪽 크기 상한은 00 §5.1의 100을 그대로 둔다.

### 검색을 빼는 것

| 관점 | 채택: 이번에는 넣지 않음(후속 이슈 제안) | `ILIKE '%검색어%'` (인덱스 없음) | `pg_trgm` GIN 인덱스 + `ILIKE` |
|---|---|---|---|
| 정확성 | 차이 없음(검색이 없다) | 제목·본문은 찾는다. 작성자 이름은 글에 없어 프로필을 묶어 찾아야 한다 | 같다 |
| 보안 | 차이 없음 | 검색어의 `%`·`_` 이스케이프를 따로 다룬다 | 같다 |
| 성능 | 차이 없음 | 검색마다 지우지 않은 모든 행의 본문을 읽는다. cursor와 함께 쓰면 쪽마다 다시 훑는다 | 인덱스로 찾지만 3글자 미만 검색어는 인덱스를 못 쓴다 |
| 메모리 | 차이 없음 | 차이 없음 | 본문 3000자 trigram 인덱스가 표보다 커질 수 있다 |
| 확장성 | 차이 없음 | 글 수에 비례해 느려진다 | 쓰기마다 인덱스 갱신 비용이 붙는다 |
| 운영 부담 | 후속 이슈 하나 | 느린 쿼리 감시 | Flyway 마이그레이션(HIGH), 확장 설치 확인(시연 서버 포함) |
| 사용자 경험 | 화면의 검색칸을 숨기거나 불러온 글 안에서만 찾게 한다 | 검색이 된다 | 검색이 된다 |
| 구현량 | 없다 | 쿼리 변형 4개가 8개가 된다 | 마이그레이션, 쿼리, 테스트 |

- AC와 `BOARD-141`에 검색이 없다. 시연(2026-12-12) 대본에도 게시판이 없다.
- 나중에 `q` 같은 쿼리 파라미터를 더해도 있던 요청과 응답은 바뀌지 않는다. 지금 빼도 되돌리기 쉽다.

### cursor 코드를 두는 곳

| 관점 | 채택: `board.application`에 같은 규칙의 package-private 사본 | 공용 패키지로 옮겨 댓글과 함께 쓴다 | 댓글의 타입을 public으로 열어 가져다 쓴다 |
|---|---|---|---|
| 정확성 | 두 사본이 갈라질 수 있다. 같은 형식(`v1:<마이크로초>:<id>`의 base64url)과 같은 테스트로 묶는다 | 하나라 갈라지지 않는다 | 하나다 |
| 보안 | 차이 없음 | 차이 없음 | 차이 없음 |
| 성능 | 차이 없음 | 차이 없음 | 차이 없음 |
| 메모리 | 차이 없음 | 차이 없음 | 차이 없음 |
| 확장성 | 세 번째 목록에서 공용으로 올린다 | 다음 목록이 바로 쓴다 | 게시판이 댓글 모듈에 묶인다 |
| 운영 부담 | 사본 두 개 | 댓글 파일 4개와 `lombok-style-files.txt`의 가운데 줄을 고친다. 그 파일은 열린 PR #389가 고치고 있다 | 댓글 `PublicSurfaceTest`(공개 타입 셋)를 깬다 |
| 사용자 경험 | 차이 없음 | 차이 없음 | 차이 없음 |
| 구현량 | 파일 둘(약 80줄) | 파일 이동과 댓글 회귀 확인 | 가장 작다 |

- 프로젝트는 두 번째 사용처에서 사본을 두고 세 번째에서 공용으로 올리는 선례가 있다(`BoardPostController.idempotencyKey`의 `shortcut:` 주석). 같은 방식으로 `shortcut:` 주석을 단다.

### 그 밖의 선택

- **읽기 자격**: 14 §9가 "로그인한 사용자 모두가 볼 수 있어요"를 글쓰기 화면 안내로 정했다. 비로그인 공개는 작성자 이름을 가입하지 않은 사람에게까지 넓히므로 처리방침 범위가 달라진다. 역할 제한은 `BOARD-141`(아티스트와 행사 관계자가 모집·교류하는 공간)과 맞지 않는다.
- **상세의 지운 글**: 작성자에게도 `404`다. 지운 글의 내용은 이미 비웠고(14 §6), 남은 칸(분류, 시각)만 보이는 상세는 쓸모가 없다. 같은 키로 다시 보낸 작성의 `404`(14 §5)와도 같다.
- **`Location`**: 새로 만든 글과 같은 키로 다시 보내 받은 글(`201`) 모두에 단다. 두 응답 모두 `201`이고 같은 글을 가리킨다. 값은 경로만 쓴다(`/api/v1/board-posts/{id}`). 서버 앞의 nginx와 주소가 바뀌어도 같은 값이다.
- **같은 시점 읽기**: `READ COMMITTED`면 글을 읽은 뒤 이름을 읽기 전에 작성자가 탈퇴할 때 두 값이 다른 시점이 된다. 댓글 목록과 같게 `REPEATABLE READ` 읽기 전용으로 묶는다. 잠금을 잡지 않으므로 쓰기와 서로 기다리지 않는다.

## 사용 예시와 타입 스케치

```java
// board.application
public record BoardPostSlice(List<BoardPostView> items, @Nullable String nextCursor) {}

public class BoardPosts {
    // 400 VALIDATION_ERROR: size·cursor·category. 지운 글은 빠진다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BoardPostSlice list(UUID callerId, @Nullable String rawCursor, @Nullable String rawSize, @Nullable String rawCategory);

    // 404 BOARD_POST_NOT_FOUND: 없거나 지운 글
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BoardPostView get(UUID callerId, UUID postId);
}

// package-private
record PostCursor(Instant createdAt, UUID id) { static @Nullable PostCursor parse(@Nullable String raw); String encode(); }
record PageSize(int value) { static PageSize parse(@Nullable String raw); }
```

```sql
-- 분류 없음, 첫 쪽 (분류 있음은 AND category = :category를 더한 문장을 따로 둔다)
SELECT id, author_id, category, title, body, created_at
FROM board_posts
WHERE deleted_at IS NULL
ORDER BY created_at DESC, id DESC
LIMIT :limit;          -- size + 1개를 읽어 다음 쪽이 있는지 안다

-- 다음 쪽
... WHERE deleted_at IS NULL AND (created_at, id) < (:createdAt, :id) ORDER BY created_at DESC, id DESC LIMIT :limit;
```

- 컨트롤러는 `cursor`·`size`·`category`를 문자열로 받아 서비스에 넘긴다. 분류를 enum으로 받으면 모르는 값이 Spring 표준 `400`(`ProblemDetail`)이 되기 때문이다(ADR board_posts/00 "분류는 DTO에서 `String`으로"). 분류 파싱은 `PostDraft`의 규칙(대소문자 구분, 목록 밖 거절)을 다시 쓴다.
- 상세의 경로 값은 작성·삭제와 같은 `BoardPostController.postId`로 검사한다.
- 문서 보정(00 §10.1): `size`는 `@Parameter(schema = @Schema(types = "integer", minimum = "1", maximum = "100", defaultValue = "20"))`, `category`는 `@Parameter(schema = @Schema(implementation = BoardCategory.class))`, 작성 `201`에는 `Location` 헤더를 적는다.

## Consequences

- 다른 회원에게 작성자 표시 이름(ARTIST 활동명, EVENT_PARTNER 소속 또는 담당자 이름)이 게시글에서도 보인다. 05 §0, 09 §0에 한 줄씩 적고, 프로필 수정 화면 안내(10 §4.1)에 게시글을 더한다.
- 작성 `201`에 `Location` 헤더가 생긴다. 헤더 추가라 연결한 화면이 깨지지 않는다. 작성 테스트의 "`Location`이 없다" 기대는 "있다"로 바뀐다(14 §10 "응답").
- `board.application`의 공개 타입이 여섯이 된다. `PublicSurfaceTest`와 14 §10 "공개 타입"을 함께 고친다.
- 공유 파일 `OpenApiDocsIntegrationTest`와 `lombok-style-files.txt`를 고친다. 열린 PR #389도 두 파일을 고친다. 검사 목록은 끝에 줄만 더한다. `SecurityConfig`, `ErrorCode`, `00_conventions.md`는 고치지 않는다.

받아들인 위험:

- 쪽 하나의 최악 크기는 기본 쪽 약 250KB, 최대 쪽 약 1.25MB다(위 "목록 항목에 본문을 주는 것").
- 넘기는 사이에 새로 쓴 글은 첫 쪽 위에 들어가 새로 고쳐야 보인다. 작성 시각보다 커밋이 늦게 끝난 글은 이미 지나간 위치에 들어가 새로 고쳐야 보인다(10 §5.3과 같다).
- 서버 검색이 없어 화면이 검색칸을 숨기거나, 불러온 글 안에서만 찾는다.
- 정지된 작성자의 글과 이름은 그대로 보인다(14 §4.1, 관리 기능에서 정한다).
- cursor 코드 사본이 두 개다. 세 번째 목록이 생기면 공용으로 올린다.

함께 할 일(지휘 세션이 Linear·Slack에 올린다):

| 대상 | 할 일 |
|---|---|
| 구현 세션 | 실제 쿼리 네 개(분류 없음·있음 × 첫 쪽·다음 쪽)의 `EXPLAIN`을 Testcontainers에서 보고 PR 검증 상세에 적는다(ADR board_posts/00 V24 절이 요구한 재확인) |
| NSU-133, NSU-165 | 처리방침 이용 항목에 "게시글 작성자 표시 이름(ARTIST 활동명, EVENT_PARTNER 소속 또는 담당자 이름)이 로그인 사용자에게 보인다"를 넣는다. 실사용자에게 게시판을 열기 전(프론트 연결·공개 전)에 끝낸다(14 §9) |
| 프론트(이성범 님) | 연결 요청은 이 PR이 머지 준비가 되면 지휘 세션이 `#dev`에 올린다. 화면 필드와 계약의 차이(`type`→`category`, `author` 문자열→`{role, name}`, `owner`→`isMine`, `date`→`createdAt`), "더 보기" cursor, 검색칸, 수정 버튼(NSU-220 전 없음), "샘플 게시글" 표시 제거, `author.name = null` 고정 문구, 작성 `201`의 `Location`은 읽지 않아도 된다(본문 `id`로 충분하다). 연결할 때 처리방침 9번의 브라우저 저장 목록에서 게시판을 뺀다(ADR board_posts/00 "함께 할 일", #358이 행사를 뺀 것과 같다) |
| 후속 이슈(제안) | 게시판 검색(제목·본문). 화면 요구가 생기면 인덱스와 함께 정한다 |

## Excluded

| 뺀 것 | 이유 | 다시 볼 때 |
|---|---|---|
| 서버 검색 | AC 밖. 한국어 부분 검색 인덱스는 Flyway(HIGH)다 | 후속 이슈 |
| 전체 글 수(`totalElements`), 쪽 번호 | cursor 방식은 주지 않는다(00 §5.1). 화면에 쪽 번호가 없다 | 화면 요구가 생기면 |
| 비로그인 열람 | 작성자 이름 공개 범위가 넓어진다(처리방침 범위). 14 §9가 로그인 사용자 공개로 정했다 | 공개 범위 정책이 바뀌면 |
| 내 글만 보기, 작성자별 목록 | AC 밖. 작성자 id를 응답에 주지 않는다(14 §4) | 프로필 공개(NSU-79) 때 |
| 목록 정렬 선택(오래된순 등) | 화면에 없다 | 화면 요구가 생기면 |
| 조회수, 댓글 수 | SSOT에 없다 | 필요해지면 |
| 읽기 요청 한도 | 읽기는 데이터를 만들지 않는다. 댓글 목록과 같다 | 남용이 보이면 |
| 새 인덱스·마이그레이션 | V24의 두 인덱스가 정렬·필터와 같다 | 실제 계획이 다르면 |
| 지운 글의 상세(작성자에게) | 내용이 비어 쓸모가 없다 | - |
| 외부 공개 API(`public-api-scout`) | 외부 데이터·서비스가 필요 없는 기능이다 | - |

## Reused

| 쓴 것 | 쓰는 곳 |
|---|---|
| `CommunityAuthors.displayOf`(NSU-52) | 쪽 하나의 작성자 표시 이름을 한 번에 읽는다 |
| `BoardPostView`, `BoardPostResponse`(NSU-52) | 목록 항목과 상세의 응답 모양 |
| V24 부분 인덱스 두 개 | 전체·분류별 최신순 목록 |
| `BoardPostController.postId`, `INVALID_BOARD_POST_ID`·`BOARD_POST_NOT_FOUND` | 상세의 경로 검사와 없는 글 |
| 댓글 `CommentCursor`·`PageSize`의 규칙 | 같은 형식의 package-private 사본(위 "cursor 코드를 두는 곳") |
| `StatementCountingConfiguration` | 작성자 수와 관계없이 쪽 하나의 SQL 문장 수가 같은지 확인 |

## Rejected Alternatives

- **offset 방식**: 위 "목록 방식". 새 글이 계속 앞에 들어오는 목록에서 겹침·빠짐이 생기고, V24의 keyset 전제와 어긋난다.
- **목록에서 본문을 자르거나 빼기**: 위 "목록 항목에 본문을 주는 것". 같은 키의 뜻이 둘이 되거나 14 §4를 바꾼다.
- **서버 검색을 이번에 넣기**: 위 "검색을 빼는 것". AC 밖이고 마이그레이션이 필요하다.
- **cursor 코드를 공용으로 옮기기**: 위 "cursor 코드를 두는 곳". 열린 PR #389와 같은 공유 파일을 가운데에서 고치고 댓글 회귀 범위가 넓어진다.
- **분류 필터를 `OR` 한 문장으로**: generic plan에서 분류 인덱스를 고르지 못할 수 있다(결정 9).
