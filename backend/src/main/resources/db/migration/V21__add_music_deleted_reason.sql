-- AI가 거절해 지운 곡의 삭제 사유 (ADR music_upload/05 §8, NSU-205)
-- ALTER TABLE이 업로드 트랜잭션을 오래 막지 않게 잠금 대기를 3초로 둔다(V19와 같은 이유)
SET LOCAL lock_timeout = '3s';

ALTER TABLE music ADD COLUMN deleted_reason VARCHAR(32);

ALTER TABLE music
    ADD CONSTRAINT ck_music_deleted_reason CHECK (deleted_reason IN ('AI_INPUT_REJECTED'));

-- 삭제한 곡에는 사유가 있고, 삭제하지 않은 곡에는 사유가 없다
ALTER TABLE music
    ADD CONSTRAINT ck_music_deleted_reason_pair CHECK ((deleted_at IS NULL) = (deleted_reason IS NULL));

-- 업로드 검사 5-1. 실패한 revision을 아티스트·파일 해시로 찾는다. 곡 행은 PK로 붙인다
CREATE INDEX idx_music_audio_revisions_failed_sha256
    ON music_audio_revisions (artist_id, sha256)
    WHERE processing_status = 'FAILED';
