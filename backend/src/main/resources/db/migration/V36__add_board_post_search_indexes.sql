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
        RAISE EXCEPTION 'board_posts의 trigram 인덱스 둘이 V36 정의와 다르다(같은 이름의 다른 객체가 있을 수 있다)';
    END IF;
END $$;
