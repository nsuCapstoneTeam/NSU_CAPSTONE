package com.nsu.capstone.profileimage;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이미지 표와 삭제 대기열의 SQL(ADR profile_image/00 D6~D8). 트랜잭션 경계는 부르는 쪽이 정한다. */
@Repository
@RequiredArgsConstructor
class ProfileImageTable {

    private final JdbcClient jdbc;

    /** 이 트랜잭션의 잠금 대기를 3초로 제한한다. */
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /** @return 지운 행의 객체 키. 이미지가 없었으면 빈 값 */
    Optional<String> remove(UUID userId) {
        return jdbc.sql("DELETE FROM profile_images WHERE user_id = :userId RETURNING object_key")
                .param("userId", userId)
                .query(String.class)
                .optional();
    }

    /** 객체를 지웠다고 적는다. 늦게 도착한 업로드가 되살렸을 수 있어 유예 시간 뒤에 한 번 더 지운다. */
    void markDeleted(String objectKey, Duration grace) {
        jdbc.sql("UPDATE profile_image_deletions SET deleted_at = now(),"
                        + " due_at = now() + make_interval(secs => :graceSeconds) WHERE object_key = :objectKey")
                .param("graceSeconds", grace.toSeconds())
                .param("objectKey", objectKey)
                .update();
    }

    /** 객체를 바로 지울 대상으로 대기열에 넣는다. */
    void enqueueDeletion(String objectKey) {
        jdbc.sql("INSERT INTO profile_image_deletions (object_key, due_at) VALUES (:objectKey, now())")
                .param("objectKey", objectKey)
                .update();
    }
}
