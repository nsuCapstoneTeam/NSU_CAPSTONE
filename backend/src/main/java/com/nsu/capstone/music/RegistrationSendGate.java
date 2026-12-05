package com.nsu.capstone.music;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** AI로 보내기 전 확인(ADR music_upload/06 §6). 자격 조각은 점유와 stuck 문장도 함께 쓴다. */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class RegistrationSendGate {

    /** 동의 판정은 AI 추천 모듈의 공개 뷰만 읽는다(ADR ai_recommendation_optin/00 결정 12). */
    private static final String ENABLED_ARTISTS = "SELECT artist_id FROM ai_recommendation_enabled_artists";

    private final JdbcClient jdbc;

    private final Budgets budgets;

    /** 동의한 아티스트를 고르는 조각. 세 인자 생성자로 바꾸는 것은 시험뿐이다. */
    private final String enabledArtists;

    RegistrationSendGate(JdbcClient jdbc, Budgets budgets) {
        this(jdbc, budgets, ENABLED_ARTISTS);
    }

    /** {@code claimed}의 점유가 살아 있고 곡이 아직 자격이 있을 때만 다음 호출을 허락한다. */
    GateResult checkRegister(ClaimedRevision claimed, Call call) {
        try {
            Optional<GateResult> allowed = switch (call) {
                case PUT -> markBusy(claimed);
                case GET, WINDOW ->
                    statement("SELECT 1 " + sendable(), claimed, call)
                            .query(Integer.class)
                            .optional()
                            .map(found -> new GateResult.Allowed(Optional.empty()));
            };
            return allowed.orElseGet(GateResult.Blocked::new);
        } catch (DataAccessException e) {
            log.warn("AI로 보내기 전 확인에 실패해 보내지 않는다: {}", e.getClass().getSimpleName());
            return new GateResult.Unknown();
        }
    }

    /** 통지는 원본을 보내지 않아 동의를 보지 않는다. {@code ACTIVE}인 최신 revision이고 곡이 지워지지 않았을 때만 허락한다(§12). */
    GateResult checkNotify(RevisionRef ref) {
        try {
            return jdbc.sql("""
                    SELECT 1 FROM music m
                    JOIN music_audio_revisions r ON r.music_id = m.id AND r.audio_revision = m.audio_revision
                    WHERE m.id = :musicId AND r.audio_revision = :audioRevision
                        AND r.processing_status = 'ACTIVE' AND m.deleted_at IS NULL
                    """)
                    .param("musicId", ref.musicId())
                    .param("audioRevision", ref.audioRevision())
                    .query(Integer.class)
                    .optional()
                    .<GateResult>map(found -> new GateResult.Allowed(Optional.empty()))
                    .orElseGet(GateResult.Blocked::new);
        } catch (DataAccessException e) {
            log.warn("AI로 통지하기 전 확인에 실패해 보내지 않는다: {}", e.getClass().getSimpleName());
            return new GateResult.Unknown();
        }
    }

    /** AI가 이 revision을 처리 중이라고 답했을 때, 점유가 유효하면 기한을 {@code aiBusyHold}만큼 늘린다. 줄이지는 않는다(§5). */
    void holdBusy(ClaimedRevision claimed) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET ai_busy_until = GREATEST(ai_busy_until, now() + make_interval(secs => :holdSeconds)), updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                    AND lease_until > now()
                """)
                .param("holdSeconds", seconds(budgets.aiBusyHold()))
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .update();
    }

    /** AI가 이 revision의 처리가 끝났다고 답했을 때 기한을 비운다. 답을 적용하지 못해도 자리는 돌려준다(§5). */
    void clearBusy(ClaimedRevision claimed) {
        jdbc.sql("""
                UPDATE music_audio_registrations SET ai_busy_until = NULL, updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                """)
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .update();
    }

    /** 확인과 "AI가 처리 중일 수 있음" 표시가 한 문장이라 표시 없이 나가는 PUT이 없다. */
    private Optional<GateResult> markBusy(ClaimedRevision claimed) {
        String sql = """
                WITH prev AS (SELECT g.music_id, g.audio_revision, g.ai_busy_until %s FOR UPDATE OF g)
                UPDATE music_audio_registrations g
                SET ai_busy_until = GREATEST(COALESCE(g.ai_busy_until, now()), now() + make_interval(secs => :busySeconds)),
                    updated_at = now()
                FROM prev
                WHERE g.music_id = prev.music_id AND g.audio_revision = prev.audio_revision
                RETURNING prev.ai_busy_until AS previous, g.ai_busy_until AS marked
                """.formatted(sendable());
        return statement(sql, claimed, Call.PUT)
                .param("busySeconds", seconds(budgets.register().plus(budgets.aiBusyHold())))
                .query((rs, rowNum) -> new BusyMark(
                        Optional.ofNullable(rs.getObject("previous", OffsetDateTime.class)),
                        rs.getObject("marked", OffsetDateTime.class)))
                .optional()
                .map(mark -> new GateResult.Allowed(Optional.of(mark)));
    }

    private JdbcClient.StatementSpec statement(String sql, ClaimedRevision claimed, Call call) {
        return jdbc.sql(sql)
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .param("callBudgetSeconds", seconds(budgets.of(call)));
    }

    /** 자격 조각에 이 시도의 점유와 남은 시간을 더한 조건. 한 문장이라 모두 같은 순간에 참이다. */
    private String sendable() {
        return """
                FROM music m
                JOIN music_audio_revisions r ON r.music_id = m.id
                JOIN music_audio_registrations g ON g.music_id = r.music_id AND g.audio_revision = r.audio_revision
                WHERE m.id = :musicId AND r.audio_revision = :audioRevision
                    AND g.lease_token = :token AND g.lease_until > now() + make_interval(secs => :callBudgetSeconds)
                    AND %s
                """.formatted(eligibleSql());
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    /** {@code music m}과 {@code music_audio_revisions r}를 함께 읽는 문장에 붙이는 자격 조건 */
    String eligibleSql() {
        return """
                m.deleted_at IS NULL AND m.suspended_at IS NULL AND m.rights_basis IN ('DECLARED', 'VERIFIED')
                AND r.audio_revision = m.audio_revision AND r.processing_status = 'PROCESSING'
                AND NOT EXISTS (SELECT 1 FROM music_audio_revisions a
                    WHERE a.music_id = m.id AND a.processing_status = 'ACTIVE')
                AND m.artist_id IN (%s)
                """.formatted(enabledArtists);
    }

    /** 게이트 바로 다음의 호출 */
    enum Call {
        GET,
        PUT,
        WINDOW
    }

    /** 호출 종류마다 그 호출이 끝나는 데 걸릴 수 있는 최대 시간과, PUT 뒤 AI가 처리 중일 수 있다고 보는 시간 */
    record Budgets(Duration status, Duration register, Duration window, Duration aiBusyHold) {

        private Duration of(Call call) {
            return switch (call) {
                case GET -> status;
                case PUT -> register;
                case WINDOW -> window;
            };
        }
    }

    sealed interface GateResult {

        /** {@code mark}는 PUT 게이트만 준다. */
        record Allowed(Optional<BusyMark> mark) implements GateResult {}

        record Blocked() implements GateResult {}

        /** 확인 문장이 실패해 알 수 없다. */
        record Unknown() implements GateResult {}
    }

    /** PUT 게이트가 바꾸기 전과 쓴 {@code ai_busy_until}. 처리 전에 거절된 PUT은 이 값으로 되돌린다. */
    record BusyMark(Optional<OffsetDateTime> previous, OffsetDateTime marked) {}
}
