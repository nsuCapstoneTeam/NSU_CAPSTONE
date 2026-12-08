-- 행사 찾기 목록의 정렬 순서(15 행사 찾기 API §5, ADR event_management/07 결정 4·9).
-- 3초 안에 락을 얻지 못하면 실패시킨다(V14와 같다).
SET LOCAL lock_timeout = '3s';

-- 취소·삭제한 행사는 목록에 없어 담지 않는다. 만드는 동안 쓰기를 막는다(읽기는 막지 않는다).
-- 머지 시점의 행 수가 많으면 V6의 규칙대로 CONCURRENTLY 별도 파일로 나눈다.
CREATE INDEX idx_events_open_start_at ON events (start_at, id)
    WHERE deleted_at IS NULL AND status = 'OPEN';
