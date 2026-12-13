package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.identity.support.UuidV7Generator;
import com.nsu.capstone.music.SignedAudioUrl;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 재생 기록 표({@code audio_url_issuances})의 쓰기. 주소는 저장하지 않는다. */
@Repository
@RequiredArgsConstructor
class AudioUrlIssuanceTable {

    private final JdbcClient jdbc;
    private final UuidV7Generator ids;

    /** 부르는 쪽이 잠금을 잡고 판정한 트랜잭션 안에서만 쓴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void insertEventRecommendation(UUID userId, UUID resultId, MusicRevision issued, SignedAudioUrl url) {
        jdbc.sql("""
                        INSERT INTO audio_url_issuances
                            (id, source, user_id, recommendation_result_id, music_id, audio_revision, issued_at,
                             expires_at)
                        VALUES (:id, 'EVENT_RECOMMENDATION', :userId, :resultId, :musicId, :audioRevision, :issuedAt,
                                :expiresAt)
                        """)
                .param("id", ids.generate())
                .param("userId", userId)
                .param("resultId", resultId)
                .param("musicId", issued.musicId())
                .param("audioRevision", issued.audioRevision())
                .param("issuedAt", utc(url.issuedAt()))
                .param("expiresAt", utc(url.expiresAt()))
                .update();
    }

    /** 즉시 추천은 저장한 결과가 없어 결과 칸이 비어 있다. 부르는 쪽 조건은 위와 같다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void insertInstantRecommendation(UUID userId, MusicRevision issued, SignedAudioUrl url) {
        jdbc.sql("""
                        INSERT INTO audio_url_issuances
                            (id, source, user_id, recommendation_result_id, music_id, audio_revision, issued_at,
                             expires_at)
                        VALUES (:id, 'INSTANT_RECOMMENDATION', :userId, NULL, :musicId, :audioRevision, :issuedAt,
                                :expiresAt)
                        """)
                .param("id", ids.generate())
                .param("userId", userId)
                .param("musicId", issued.musicId())
                .param("audioRevision", issued.audioRevision())
                .param("issuedAt", utc(url.issuedAt()))
                .param("expiresAt", utc(url.expiresAt()))
                .update();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
