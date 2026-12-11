-- 게시글 수정 시각(14 §14, ADR board_posts/02 결정 7). 고친 적이 없으면 NULL이다.
-- 3초 안에 락을 얻지 못하면 실패시킨다(V33과 같다).
SET LOCAL lock_timeout = '3s';

-- NULL 허용·기본값 없는 열 추가는 카탈로그만 바꾼다. 표를 다시 쓰거나 훑지 않는다.
-- ACCESS EXCLUSIVE는 커밋까지 잠깐 쥔다.
-- 이 파일이 커밋된 뒤 Flyway 기록이 커밋되기 전에 앱이 멈추면 열만 남는다.
-- 그때 다시 돌아도 실패하지 않게 IF NOT EXISTS로 두고, 남은 열이 이 정의와 같은지 바로 아래에서 확인한다.
ALTER TABLE board_posts ADD COLUMN IF NOT EXISTS edited_at TIMESTAMPTZ;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_attribute
        WHERE attrelid = 'board_posts'::regclass
          AND attname = 'edited_at'
          AND NOT attisdropped
          AND atttypid = 'timestamptz'::regtype
          AND atttypmod IN (-1, 6)
          AND NOT attnotnull
          AND NOT atthasdef
    ) THEN
        RAISE EXCEPTION 'board_posts.edited_at 정의가 V35와 다르다: timestamptz(마이크로초), NULL 허용, 기본값 없음이어야 한다';
    END IF;
END $$;
