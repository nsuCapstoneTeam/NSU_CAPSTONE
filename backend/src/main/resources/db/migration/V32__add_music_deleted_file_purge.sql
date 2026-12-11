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

-- 배포 전에 지운 곡(AI 거절)도 정리 대상이다. 중단된 채 지운 곡은 문서를 남긴다. 트리거를 만들기 전에 채운다
UPDATE music SET objects_retain_documents = true WHERE deleted_at IS NOT NULL AND suspended_at IS NOT NULL;

-- 삭제하는 UPDATE에서만 그 순간의 권리 중단 여부를 남긴다. 그 밖의 UPDATE는 이 칸을 바꾸지 못한다
CREATE FUNCTION music_retain_documents_on_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.deleted_at IS NULL AND NEW.deleted_at IS NOT NULL THEN
        NEW.objects_retain_documents := NEW.suspended_at IS NOT NULL;
    ELSE
        NEW.objects_retain_documents := OLD.objects_retain_documents;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_music_retain_documents_on_delete BEFORE UPDATE ON music
    FOR EACH ROW EXECUTE FUNCTION music_retain_documents_on_delete();

-- 정리 작업이 맡을 곡. 키는 정리 작업의 정렬과 같다. 정리를 마치면 인덱스에서 빠지므로 크기가 밀린 곡 수만큼이다
CREATE INDEX idx_music_objects_purge_pending ON music ((COALESCE(objects_purge_due_at, deleted_at)), id)
    WHERE deleted_at IS NOT NULL AND objects_purged_at IS NULL;
