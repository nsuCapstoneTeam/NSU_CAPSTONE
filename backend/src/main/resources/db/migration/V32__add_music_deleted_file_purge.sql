-- 아티스트의 곡 삭제와 삭제한 곡의 파일 정리 (ADR music_upload/09, NSU-103)
-- ALTER TABLE이 곡 쓰기를 오래 막지 않게 잠금 대기를 3초로 둔다(V19·V21과 같은 이유)
SET LOCAL lock_timeout = '3s';

ALTER TABLE music
    DROP CONSTRAINT ck_music_deleted_reason,
    ADD CONSTRAINT ck_music_deleted_reason CHECK (deleted_reason IN ('AI_INPUT_REJECTED', 'ARTIST_DELETED')),
    ADD COLUMN objects_purged_at TIMESTAMPTZ,
    ADD COLUMN objects_purge_attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN objects_purge_due_at TIMESTAMPTZ,
    ADD COLUMN objects_retain_documents BOOLEAN NOT NULL DEFAULT false,
    ADD CONSTRAINT ck_music_objects_purge_attempts CHECK (objects_purge_attempts >= 0),
    -- 정리 칸은 삭제한 곡에만 쓴다
    ADD CONSTRAINT ck_music_objects_purge_only_deleted CHECK (
        deleted_at IS NOT NULL
        OR (objects_purged_at IS NULL AND objects_purge_due_at IS NULL AND objects_purge_attempts = 0
            AND NOT objects_retain_documents));
