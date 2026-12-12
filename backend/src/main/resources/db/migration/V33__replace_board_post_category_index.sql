-- 분류 목록(14 §13.3, ADR board_posts/01 결정 9). 분류마다 부분 인덱스를 두고 V24의 분류 인덱스를 지운다.
-- transaction_timeout을 건 때부터 커밋을 시작할 때까지 10초를 넘으면 DB가 연결을 끊고 파일 전체를 되돌린다(db_timeouts/00 결정 4의 누적 10초).
-- 역할·DB·연결 설정에서 물려받아 이미 도는 타이머는 SET LOCAL로 줄지 않으므로, 먼저 끄고 다시 건다.
SET LOCAL transaction_timeout = 0;
SET LOCAL transaction_timeout = '10s';
-- 3초 안에 락을 얻지 못하면 실패시킨다(V28과 같다).
SET LOCAL lock_timeout = '3s';

-- 만드는 동안 쓰기를 막는다(읽기는 막지 않는다).
CREATE INDEX idx_board_posts_recruitment_latest ON board_posts (created_at DESC, id DESC)
    WHERE deleted_at IS NULL AND category = 'RECRUITMENT';
CREATE INDEX idx_board_posts_free_latest ON board_posts (created_at DESC, id DESC)
    WHERE deleted_at IS NULL AND category = 'FREE';

-- 읽기도 막는 락(ACCESS EXCLUSIVE)이라 맨 끝에 둔다. 커밋까지만 잡는다.
DROP INDEX idx_board_posts_category_latest;
