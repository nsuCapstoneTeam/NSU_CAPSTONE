package com.nsu.capstone.recommendation.result;

import com.nsu.capstone.event.domain.MusicConditions;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 추천 결과 두 표({@code recommendation_results}, {@code recommendation_result_items})의 쓰기와 읽기. */
@Repository
@RequiredArgsConstructor
class ResultTable {

    /** 지금 저장하는 행사 지문의 형식 번호. 지문 형식을 바꾸는 이슈가 올린다. */
    static final int FINGERPRINT_VERSION = 1;

    private final JdbcClient jdbc;
    private final JdbcTemplate batches;

    /** 머리 행과 곡 행이 함께 남아야 하므로 부르는 쪽의 트랜잭션 안에서만 쓴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    StoredResult insert(ResultDraft draft, Instant createdAt) {
        // TIMESTAMPTZ는 마이크로초까지다. 돌려주는 값과 다시 읽는 값이 같아야 한다.
        Instant stored = createdAt.truncatedTo(ChronoUnit.MICROS);
        insertHead(draft, stored);
        List<StoredItem> items = rankedItems(draft.ranking());
        insertItems(draft, items);
        return new StoredResult(
                draft.id(),
                draft.eventId(),
                stored,
                draft.conditions(),
                draft.fingerprint(),
                FINGERPRINT_VERSION,
                items);
    }

    /** 이 트랜잭션 안의 잠금 대기를 3초로 묶는다. 트랜잭션이 끝나면 원래 값으로 돌아간다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void limitLockWait() {
        jdbc.sql("SET LOCAL lock_timeout = '3s'").update();
    }

    /**
     * INSERT의 외래 키 검사보다 먼저 요청자 행을 잠근다. 탈퇴는 users 행을 잠근 뒤 행사 행을 바꾸므로, 저장이 행사 행의 잠금을 쥔 채
     * users를 기다리면 서로 기다린다(ADR authentication/02 D3).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockRequesterAccount(UUID requester) {
        jdbc.sql("SELECT 1 FROM users WHERE id = :requester FOR KEY SHARE")
                .param("requester", requester)
                .query(Integer.class)
                .optional();
    }

    /** 같은 요청자의 저장을 한 줄로 세운다. 트랜잭션이 끝나면 풀린다. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockRequester(UUID requester) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('recommendation_quota:' || :requester, 0))")
                .param("requester", requester)
                .query()
                .singleRow();
    }

    /** 그 행사의 결과인지. */
    boolean exists(UUID resultId, UUID eventId) {
        return jdbc.sql(
                        "SELECT EXISTS (SELECT 1 FROM recommendation_results WHERE id = :resultId AND event_id = :eventId)")
                .param("resultId", resultId)
                .param("eventId", eventId)
                .query(Boolean.class)
                .single();
    }

    /** 그 행사의 최신 결과. 만든 시각이 같으면 ID가 큰 쪽이다. */
    Optional<UUID> latestId(UUID eventId) {
        return jdbc.sql("""
                        SELECT id FROM recommendation_results
                        WHERE event_id = :eventId ORDER BY created_at DESC, id DESC LIMIT 1
                        """).param("eventId", eventId).query(UUID.class).optional();
    }

    /** 그 결과에 담긴 곡과 저장할 때의 revision. */
    Optional<MusicRevision> findItem(UUID resultId, UUID musicId) {
        return jdbc.sql("""
                        SELECT audio_revision FROM recommendation_result_items
                        WHERE result_id = :resultId AND music_id = :musicId
                        """)
                .param("resultId", resultId)
                .param("musicId", musicId)
                .query(Long.class)
                .optional()
                .map(audioRevision -> new MusicRevision(musicId, audioRevision));
    }

    /** 그 행사에서 마지막으로 저장한 결과의 만든 시각. */
    Optional<Instant> latestCreatedAt(UUID eventId) {
        return jdbc.sql("""
                        SELECT created_at FROM recommendation_results
                        WHERE event_id = :eventId ORDER BY created_at DESC, id DESC LIMIT 1
                        """)
                .param("eventId", eventId)
                .query((rs, row) ->
                        rs.getObject("created_at", OffsetDateTime.class).toInstant())
                .optional();
    }

    /** 그 사용자가 요청해 {@code from}부터 저장된 결과의 수. */
    int countRequestedSince(UUID requester, Instant from) {
        return jdbc.sql("""
                        SELECT count(*) FROM recommendation_results
                        WHERE requested_by = :requester AND created_at >= :from
                        """)
                .param("requester", requester)
                .param("from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC))
                .query(Integer.class)
                .single();
    }

    private void insertHead(ResultDraft draft, Instant createdAt) {
        MusicConditions conditions = draft.conditions();
        jdbc.sql("""
                        INSERT INTO recommendation_results
                            (id, event_id, requested_by, created_at, event_type, genres, mood, tempo, vocal, keyphrase,
                             mapping_version, result_version, event_fingerprint, fingerprint_version)
                        VALUES (:id, :eventId, :requestedBy, :createdAt, :eventType, :genres, :mood, :tempo, :vocal,
                                :keyphrase, :mappingVersion, :resultVersion, :eventFingerprint, :fingerprintVersion)
                        """)
                .param("id", draft.id())
                .param("eventId", draft.eventId())
                .param("requestedBy", draft.requestedBy())
                .param("createdAt", OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC))
                .param("eventType", name(conditions.eventType()))
                .param("genres", conditions.genres().stream().map(Enum::name).toArray(String[]::new))
                .param("mood", name(conditions.mood()))
                .param("tempo", name(conditions.tempo()))
                .param("vocal", name(conditions.vocal()))
                .param("keyphrase", draft.keyphrase())
                .param("mappingVersion", draft.mappingVersion())
                .param("resultVersion", draft.ranking().resultVersion())
                .param("eventFingerprint", draft.fingerprint().value())
                .param("fingerprintVersion", FINGERPRINT_VERSION)
                .update();
    }

    /** 리스트 순서가 rank다. */
    private static List<StoredItem> rankedItems(Ranking ranking) {
        List<StoredItem> items = new ArrayList<>();
        for (RankedMusic entry : ranking.entries()) {
            items.add(new StoredItem(
                    items.size() + 1,
                    entry.revision(),
                    entry.similarity(),
                    entry.music().passedConditions()));
        }
        return List.copyOf(items);
    }

    /** 곡 행은 한 번의 배치로 보낸다. 곡 수만큼 왕복하지 않는다. */
    private void insertItems(ResultDraft draft, List<StoredItem> items) {
        batches.batchUpdate(
                """
                INSERT INTO recommendation_result_items
                    (result_id, rank, music_id, audio_revision, music_similarity, passed_conditions)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                items.stream()
                        .map(item -> new Object[] {
                            draft.id(),
                            item.rank(),
                            item.revision().musicId(),
                            item.revision().audioRevision(),
                            item.similarity(),
                            item.passedConditions().stream().map(Enum::name).toArray(String[]::new)
                        })
                        .toList());
    }

    private static String name(Enum<?> value) {
        return value == null ? null : value.name();
    }
}
