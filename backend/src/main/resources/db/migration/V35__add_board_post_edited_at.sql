-- 게시글 수정 시각(14 §14, ADR board_posts/02 결정 7). 고친 적이 없으면 NULL이다.
-- 3초 안에 락을 얻지 못하면 실패시킨다(V33과 같다).
SET LOCAL lock_timeout = '3s';

-- NULL 허용·기본값 없는 열 추가는 카탈로그만 바꾼다. 표를 다시 쓰거나 훑지 않는다.
-- ACCESS EXCLUSIVE는 커밋까지 잠깐 쥔다.
ALTER TABLE board_posts ADD COLUMN IF NOT EXISTS edited_at TIMESTAMPTZ;
