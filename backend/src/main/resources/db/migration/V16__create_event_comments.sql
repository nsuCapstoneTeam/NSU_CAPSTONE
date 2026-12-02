-- PUBLIC 행사 댓글과 1단계 답글. 근거: docs/api/10_event_comments.md, ADR event_comments/00.
-- 작성자 이름·역할은 저장하지 않는다(프로필과 users가 가진다). 삭제는 행을 남기고 본문을 비운다.

-- FK를 만들 때 users·events에 SHARE ROW EXCLUSIVE 락이 필요하다. 긴 트랜잭션이 두 표를 붙잡고 있으면 이 문장이
-- 락 대기열에서 줄을 서고, 그 뒤에 온 가입·행사 등록도 함께 멈춘다. 3초 안에 락을 얻지 못하면 마이그레이션을
-- 실패시킨다(V7과 같은 규칙). SET LOCAL이라 이 마이그레이션 트랜잭션에서만 적용된다.
SET LOCAL lock_timeout = '3s';

CREATE TABLE event_comments (
    id              UUID PRIMARY KEY,                       -- UUIDv7, 앱이 만든다
    event_id        UUID NOT NULL REFERENCES events (id),   -- 행사는 소프트 삭제만 한다
    author_id       UUID NOT NULL REFERENCES users (id),
    parent_id       UUID,                                   -- 답글이면 최상위 댓글 id
    is_reply        BOOLEAN GENERATED ALWAYS AS (parent_id IS NOT NULL) STORED,
    parent_is_reply BOOLEAN GENERATED ALWAYS AS (CASE WHEN parent_id IS NOT NULL THEN FALSE END) STORED,
    body            VARCHAR(1000),                          -- 코드포인트 1000자, 지우면 NULL
    created_at      TIMESTAMPTZ NOT NULL,                   -- 마이크로초(cursor와 같은 값)
    edited_at       TIMESTAMPTZ,
    deleted_at      TIMESTAMPTZ,
    CONSTRAINT ck_event_comments_body CHECK (char_length(btrim(body)) >= 1),
    CONSTRAINT ck_event_comments_deleted_body CHECK ((deleted_at IS NULL) = (body IS NOT NULL)),
    -- 지우면 수정 시각도 비운다
    CONSTRAINT ck_event_comments_deleted_edit CHECK (deleted_at IS NULL OR edited_at IS NULL),
    CONSTRAINT uk_event_comments_thread_key UNIQUE (id, event_id, is_reply),
    -- FK 하나가 "부모는 같은 행사"와 "부모는 최상위 댓글(답글 1단계)"을 함께 강제한다
    CONSTRAINT fk_event_comments_parent FOREIGN KEY (parent_id, event_id, parent_is_reply)
        REFERENCES event_comments (id, event_id, is_reply)
);

-- 스레드 목록: 행사별 최상위 댓글 keyset(자리 표시는 행마다 아래 인덱스로 EXISTS 확인)
CREATE INDEX idx_event_comments_roots
    ON event_comments (event_id, created_at DESC, id DESC) WHERE parent_id IS NULL;

-- 답글 목록, replyCount, 자리 표시 판정을 한 인덱스가 맡는다
CREATE INDEX idx_event_comments_live_replies
    ON event_comments (parent_id, created_at, id) WHERE deleted_at IS NULL AND parent_id IS NOT NULL;
