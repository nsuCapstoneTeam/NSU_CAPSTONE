package com.nsu.capstone.verification.evidence.wish;

import com.nsu.capstone.trust.profile.domain.VerificationType;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** evidence_verification_wishes 표 접근. */
@Repository
@RequiredArgsConstructor
class EvidenceVerificationWishTable {

    private final JdbcClient jdbc;

    /**
     * 이 트랜잭션이 잠금 하나를 기다리는 시간을 3초로 제한한다(계약 21 §6.2). SET LOCAL이라 이 트랜잭션에만 적용된다.
     * 트랜잭션 밖에서 부르면 아무것도 제한하지 못해 MANDATORY가 거절한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    void insertIfAbsent(UUID artistId, VerificationType type, Instant wishedAt) {
        jdbc.sql("""
                        INSERT INTO evidence_verification_wishes (artist_id, verification_type, wished_at)
                        VALUES (:artistId, :verificationType, :wishedAt)
                        ON CONFLICT (artist_id, verification_type) DO NOTHING""")
                .param("artistId", artistId)
                .param("verificationType", type.name())
                .param("wishedAt", wishedAt.atOffset(ZoneOffset.UTC))
                .update();
    }

    void delete(UUID artistId, VerificationType type) {
        jdbc.sql(
                        "DELETE FROM evidence_verification_wishes WHERE artist_id = :artistId AND verification_type = :verificationType")
                .param("artistId", artistId)
                .param("verificationType", type.name())
                .update();
    }

    List<Wish> findByArtist(UUID artistId) {
        return jdbc.sql(
                        "SELECT verification_type, wished_at FROM evidence_verification_wishes WHERE artist_id = :artistId")
                .param("artistId", artistId)
                .query((row, number) -> new Wish(
                        VerificationType.valueOf(row.getString("verification_type")),
                        row.getObject("wished_at", Timestamp.class).toInstant()))
                .list();
    }
}
