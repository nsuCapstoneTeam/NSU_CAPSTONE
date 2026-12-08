-- 자유게시판 게시글. 근거: docs/api/14_board_posts.md, ADR board_posts/00.
-- 작성자 이름은 저장하지 않는다(프로필이 가진다, SEC-120). 삭제는 행을 남기고 내용과 해시를 비운다.

-- FK를 만들 때 users에 SHARE ROW EXCLUSIVE 락이 필요하다. 긴 트랜잭션이 users를 붙잡고 있으면 이 문장이 락 대기열에서
-- 줄을 서고, 그 뒤에 온 가입도 함께 멈춘다. 3초 안에 락을 얻지 못하면 마이그레이션을 실패시킨다(V16과 같은 규칙).
SET LOCAL lock_timeout = '3s';

CREATE TABLE board_posts (
    id               UUID PRIMARY KEY,                       -- UUIDv7, 앱이 만든다
    author_id        UUID NOT NULL,
    category         VARCHAR(20) NOT NULL,                   -- BoardCategory. 값 목록은 스키마 테스트가 enum과 맞춘다
    title            VARCHAR(100),                           -- 코드포인트 100자, 한 줄. 지우면 NULL
    body             VARCHAR(3000),                          -- 코드포인트 3000자, 줄바꿈은 LF. 지우면 NULL
    created_at       TIMESTAMPTZ NOT NULL,                   -- 마이크로초(NSU-59 cursor와 같은 값)
    deleted_at       TIMESTAMPTZ,
    idempotency_key  UUID NOT NULL,                          -- 작성자마다 따로(14 §5)
    request_hash     VARCHAR(64),                            -- 정리한 내용의 SHA-256 hex. 지우면 NULL
    CONSTRAINT fk_board_posts_author FOREIGN KEY (author_id) REFERENCES users (id),
    CONSTRAINT ck_board_posts_category CHECK (category IN ('RECRUITMENT', 'FREE')),
    -- 제어 문자는 코드포인트 범위로 적는다([[:cntrl:]]는 로케일에 따라 C1을 놓칠 수 있다). 제목은 줄·문단 구분자 U+2028·U+2029도 막는다
    CONSTRAINT ck_board_posts_title CHECK (
        char_length(btrim(title)) >= 1 AND title !~ '[\x01-\x1f\x7f-\x9f\u2028\u2029]'),
    CONSTRAINT ck_board_posts_body CHECK (
        char_length(btrim(body)) >= 1 AND body !~ '[\x01-\x08\x0b-\x1f\x7f-\x9f]'),
    CONSTRAINT ck_board_posts_request_hash CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    -- 지우지 않은 글은 셋 다 있고, 지운 글은 셋 다 없다
    CONSTRAINT ck_board_posts_deleted_content
        CHECK (num_nulls(title, body, request_hash) = CASE WHEN deleted_at IS NULL THEN 0 ELSE 3 END),
    -- 같은 작성자의 같은 키는 글 하나다. 앞 열 author_id가 FK 검사와 작성자 조회(NSU-167)도 맡는다
    CONSTRAINT uk_board_posts_author_idempotency_key UNIQUE (author_id, idempotency_key)
);

-- NSU-59 목록: 전체 최신순, 분류별 최신순(keyset). 지운 글은 인덱스에 넣지 않는다
CREATE INDEX idx_board_posts_latest
    ON board_posts (created_at DESC, id DESC) WHERE deleted_at IS NULL;
CREATE INDEX idx_board_posts_category_latest
    ON board_posts (category, created_at DESC, id DESC) WHERE deleted_at IS NULL;
