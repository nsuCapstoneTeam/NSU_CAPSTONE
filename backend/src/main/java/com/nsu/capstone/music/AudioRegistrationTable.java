package com.nsu.capstone.music;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** {@code music_audio_registrations}의 SQL(ADR music_upload/06 §4·§5) */
@RequiredArgsConstructor
class AudioRegistrationTable {

    /** 지수는 상한을 둔다. 연기가 오래 쌓여도 {@code power}가 넘치지 않는다 */
    private static final String BACKOFF_SECONDS = "LEAST(:baseSeconds * power(2, LEAST(attempts, 30)), :maxSeconds)";

    private final JdbcClient jdbc;

    private final PlatformTransactionManager transactionManager;

    private final String eligible;

    private final int maxInFlight;

    private final Duration lease;

    private final Duration backoffBase;

    private final Duration backoffMax;

    /** 이 서버의 남은 자리 {@code free}만큼까지 점유한다. */
    List<ClaimedRevision> claim(int free) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.sql("SET LOCAL lock_timeout = '1s'").update();
            if (!tryClaimLock()) {
                return List.<ClaimedRevision>of();
            }
            int globalFree = maxInFlight - inUse();
            // AI가 아직 처리 중일 수 있는 곡은 이미 전역 사용 수에 들어 있어 새 추론을 더하지 않는다
            List<Candidate> busy = candidates("g.ai_busy_until > now()", free);
            List<Candidate> fresh = candidates(
                    "(g.ai_busy_until IS NULL OR g.ai_busy_until <= now())",
                    Math.max(0, Math.min(free - busy.size(), globalFree)));
            return Stream.concat(busy.stream(), fresh.stream())
                    .map(this::take)
                    .flatMap(Optional::stream)
                    .toList();
        });
    }

    /** 점유는 서버 사이에서 한 번에 하나만 돈다. 못 잡으면 기다리지 않고 이번 tick을 건너뛴다. */
    private boolean tryClaimLock() {
        return jdbc.sql("SELECT pg_try_advisory_xact_lock(hashtextextended('music-ai-registration:claim', 0))")
                .query(Boolean.class)
                .single();
    }

    /**
     * 업로드한 지 {@code after}가 지난 등록 대상 중 아직 세지 않은 곡을 {@code batch}개까지 센 것으로 적고 돌려준다. 한 문장이라 서버가
     * 여럿이어도 한 곡은 한 번만 돌아온다. 점유한 적 없는 곡의 새 행은 업로드 시각을 다음 시각으로 두어 점유 순서를 바꾸지 않는다(§14).
     */
    List<RevisionRef> markStuck(Duration after, int batch) {
        return jdbc.sql("""
                INSERT INTO music_audio_registrations (music_id, audio_revision, attempts, next_attempt_at,
                    stuck_alerted_at, created_at, updated_at)
                SELECT m.id, r.audio_revision, 0, r.created_at, now(), now(), now()
                FROM music m
                JOIN music_audio_revisions r ON r.music_id = m.id
                WHERE r.created_at < now() - make_interval(secs => :afterSeconds)
                    AND %s
                    AND NOT EXISTS (SELECT 1 FROM music_audio_registrations g
                        WHERE g.music_id = r.music_id AND g.audio_revision = r.audio_revision
                            AND g.stuck_alerted_at IS NOT NULL)
                ORDER BY r.created_at
                LIMIT :batch
                ON CONFLICT (music_id, audio_revision) DO UPDATE SET stuck_alerted_at = now(), updated_at = now()
                WHERE music_audio_registrations.stuck_alerted_at IS NULL
                RETURNING music_id, audio_revision
                """.formatted(eligible))
                .param("afterSeconds", seconds(after))
                .param("batch", batch)
                .query((rs, rowNum) ->
                        new RevisionRef(rs.getObject("music_id", UUID.class), rs.getLong("audio_revision")))
                .list();
    }

    /**
     * 통지 대기를 {@code limit}개까지 잡는다. 다음 시각을 lease 뒤로 밀어 다른 작업자가 같은 곡을 잡지 않게 하고, 잠긴 행은 기다리지
     * 않는다(§12).
     */
    List<ActiveNotifier.ActiveRevision> claimNotifications(int limit) {
        return jdbc.sql("""
                UPDATE music_audio_registrations g
                SET next_attempt_at = now() + make_interval(secs => :leaseSeconds), updated_at = now()
                FROM (SELECT n.music_id, n.audio_revision
                    FROM music_audio_registrations n
                    JOIN music_audio_revisions r ON r.music_id = n.music_id AND r.audio_revision = n.audio_revision
                    JOIN music m ON m.id = r.music_id AND m.audio_revision = r.audio_revision
                    WHERE r.processing_status = 'ACTIVE' AND m.deleted_at IS NULL
                        AND n.generation_profile_sha256 IS NOT NULL AND n.active_notified_at IS NULL
                        AND n.next_attempt_at <= now()
                    ORDER BY n.next_attempt_at
                    LIMIT :limit
                    FOR UPDATE OF n SKIP LOCKED) due
                WHERE g.music_id = due.music_id AND g.audio_revision = due.audio_revision
                RETURNING g.music_id, g.audio_revision, encode(g.generation_profile_sha256, 'hex') AS profile
                """)
                .param("leaseSeconds", seconds(lease))
                .param("limit", limit)
                .query((rs, rowNum) -> new ActiveNotifier.ActiveRevision(
                        new RevisionRef(rs.getObject("music_id", UUID.class), rs.getLong("audio_revision")),
                        new Sha256(rs.getString("profile"))))
                .list();
    }

    void markNotified(RevisionRef ref) {
        jdbc.sql("""
                UPDATE music_audio_registrations SET active_notified_at = now(), updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision
                """)
                .param("musicId", ref.musicId())
                .param("audioRevision", ref.audioRevision())
                .update();
    }

    /** 받지 못한 통지는 {@code activate}가 0으로 돌린 {@code attempts}를 다시 세며 뒤로 민다(§12). */
    void backOffNotification(RevisionRef ref) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET attempts = attempts + 1,
                    next_attempt_at = now() + make_interval(secs => %s),
                    updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision
                """.formatted(BACKOFF_SECONDS))
                .param("baseSeconds", seconds(backoffBase))
                .param("maxSeconds", seconds(backoffMax))
                .param("musicId", ref.musicId())
                .param("audioRevision", ref.audioRevision())
                .update();
    }

    /** 실패로 세는 연기. 점유를 풀고 다음 시각을 뒤로 민다. */
    void backOff(ClaimedRevision claimed, Duration retryAfter) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET attempts = attempts + 1,
                    next_attempt_at = now()
                        + make_interval(secs => GREATEST(%s, LEAST(:retryAfterSeconds, :maxSeconds))),
                    lease_token = NULL, lease_until = NULL, updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                """.formatted(BACKOFF_SECONDS))
                .param("baseSeconds", seconds(backoffBase))
                .param("maxSeconds", seconds(backoffMax))
                .param("retryAfterSeconds", seconds(retryAfter))
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .update();
    }

    /** AI가 알려 준 profile을 남긴다. 다음 시도가 상태 조회부터 할 수 있다(§7 8). */
    void rememberProfile(ClaimedRevision claimed, Sha256 profile) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET generation_profile_sha256 = decode(CAST(:profile AS text), 'hex'), updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                """)
                .param("profile", profile.hex())
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .update();
    }

    /** AI의 확정 판정을 적용 전에 남긴다. 점유를 잃었으면 아무것도 바꾸지 않는다(§7 0). */
    void recordVerdict(ClaimedRevision claimed, AttemptPolicy.AiVerdict verdict) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET ai_verdict = :kind, ai_verdict_reason = :reason, updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                """)
                .param("kind", verdict.kind().name())
                .param("reason", verdict.reason().orElse(null))
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .update();
    }

    /** 처리 전에 거절된 PUT이 더한 몫만 거둔다. 그 사이 기한이 늘었거나 점유를 잃었으면 아무것도 바꾸지 않는다(§5). */
    void restoreBusy(ClaimedRevision claimed, RegistrationSendGate.BusyMark mark) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET ai_busy_until = :previous, updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                    AND ai_busy_until = :marked
                """)
                .param("previous", mark.previous().orElse(null), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("marked", mark.marked(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .update();
    }

    /** 실패로 세지 않는 해제. 바로 다시 점유할 수 있다. */
    void release(ClaimedRevision claimed) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET next_attempt_at = now(), lease_token = NULL, lease_until = NULL, updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                """)
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .update();
    }

    /** 이 점유가 아직 이 작업자의 것인지 행을 잠그고 본다. 점유 upsert와 줄을 선다. */
    boolean lockOwned(ClaimedRevision claimed) {
        return jdbc.sql("""
                SELECT 1 FROM music_audio_registrations
                WHERE music_id = :musicId AND audio_revision = :audioRevision AND lease_token = :token
                FOR UPDATE
                """)
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .param("token", claimed.leaseToken())
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /**
     * revision이 ACTIVE가 된 트랜잭션에서 부른다. {@link #lockOwned}로 잠근 행만 바꾼다. {@code holdForNotify}면 커밋한 작업자가 바로
     * 통지하는 동안 sweep이 같은 곡을 잡지 않게 다음 시각을 lease 뒤로 둔다(§12).
     */
    void markActive(ClaimedRevision claimed, Optional<Sha256> profile, boolean holdForNotify) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET generation_profile_sha256 = decode(CAST(:profile AS text), 'hex'), attempts = 0,
                    lease_token = NULL, lease_until = NULL, ai_busy_until = NULL,
                    next_attempt_at = now() + make_interval(secs => :holdSeconds), updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision
                """)
                .param("holdSeconds", holdForNotify ? seconds(lease) : 0.0)
                .param("profile", profile.map(Sha256::hex).orElse(null))
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .update();
    }

    /**
     * revision이 FAILED가 된 트랜잭션에서 부른다. {@link #lockOwned}로 잠근 행만 바꾼다. 다시 만질 일이 없는 행이라 다음 시각을
     * 오지 않게 두어, profile이 남은 행이 통지 대기 조회 범위에 쌓이지 않게 한다.
     */
    void markFailed(ClaimedRevision claimed) {
        jdbc.sql("""
                UPDATE music_audio_registrations
                SET lease_token = NULL, lease_until = NULL, ai_busy_until = NULL, next_attempt_at = 'infinity',
                    updated_at = now()
                WHERE music_id = :musicId AND audio_revision = :audioRevision
                """)
                .param("musicId", claimed.ref().musicId())
                .param("audioRevision", claimed.ref().audioRevision())
                .update();
    }

    private int inUse() {
        return jdbc.sql("""
                SELECT count(*)
                FROM music_audio_registrations g
                JOIN music_audio_revisions r ON r.music_id = g.music_id AND r.audio_revision = g.audio_revision
                WHERE r.processing_status = 'PROCESSING' AND (g.lease_until > now() OR g.ai_busy_until > now())
                """).query(Integer.class).single();
    }

    private List<Candidate> candidates(String group, int limit) {
        return jdbc.sql("""
                SELECT m.id AS music_id, r.audio_revision, m.artist_id, r.object_key,
                    encode(r.sha256, 'hex') AS sha256, r.size_bytes
                FROM music m
                JOIN music_audio_revisions r ON r.music_id = m.id
                LEFT JOIN music_audio_registrations g
                    ON g.music_id = r.music_id AND g.audio_revision = r.audio_revision
                WHERE (g.music_id IS NULL
                        OR (g.lease_until IS NULL OR g.lease_until < now()) AND g.next_attempt_at <= now())
                    AND %s AND %s
                ORDER BY COALESCE(g.next_attempt_at, r.created_at)
                LIMIT :limit
                """.formatted(group, eligible))
                .param("limit", limit)
                .query((rs, rowNum) -> candidate(rs))
                .list();
    }

    private static Candidate candidate(ResultSet rs) throws SQLException {
        return new Candidate(
                new RevisionRef(rs.getObject("music_id", UUID.class), rs.getLong("audio_revision")),
                rs.getObject("artist_id", UUID.class),
                ObjectKey.stored(rs.getString("object_key")),
                new Sha256(rs.getString("sha256")),
                rs.getLong("size_bytes"));
    }

    /**
     * 점유가 없거나 만료됐고 다음 시각이 된 행만 가져간다. 후보를 읽은 뒤 연기됐을 수 있어 둘 다 여기서 다시 본다. 승자는 이 문장 하나가 정한다. 후보를 읽은 뒤에도
     * 옛 작업자가 판정과 profile을 남길 수 있어, 이 문장이 돌려준 값을 쓴다.
     */
    private Optional<ClaimedRevision> take(Candidate candidate) {
        UUID token = UUID.randomUUID();
        return jdbc.sql("""
                INSERT INTO music_audio_registrations (music_id, audio_revision, attempts, next_attempt_at,
                    lease_token, lease_until, created_at, updated_at)
                VALUES (:musicId, :audioRevision, 0, now(), :token, now() + make_interval(secs => :leaseSeconds),
                    now(), now())
                ON CONFLICT (music_id, audio_revision) DO UPDATE
                SET lease_token = excluded.lease_token, lease_until = excluded.lease_until, updated_at = now()
                WHERE (music_audio_registrations.lease_until IS NULL
                        OR music_audio_registrations.lease_until < now())
                    AND music_audio_registrations.next_attempt_at <= now()
                RETURNING ai_verdict, ai_verdict_reason, encode(generation_profile_sha256, 'hex') AS profile, attempts,
                    extract(epoch FROM lease_until - clock_timestamp()) AS lease_remaining_seconds
                """)
                .param("musicId", candidate.ref().musicId())
                .param("audioRevision", candidate.ref().audioRevision())
                .param("token", token)
                .param("leaseSeconds", seconds(lease))
                .query((rs, rowNum) -> claimed(candidate, token, rs))
                .optional();
    }

    private static ClaimedRevision claimed(Candidate candidate, UUID token, ResultSet rs) throws SQLException {
        Optional<String> reason = Optional.ofNullable(rs.getString("ai_verdict_reason"));
        Optional<AttemptPolicy.AiVerdict> verdict = Optional.ofNullable(rs.getString("ai_verdict"))
                .map(AttemptPolicy.AiVerdict.Kind::valueOf)
                .map(kind -> new AttemptPolicy.AiVerdict(kind, reason));
        return new ClaimedRevision(
                candidate.ref(),
                candidate.artistId(),
                candidate.key(),
                candidate.sha256(),
                candidate.sizeBytes(),
                Optional.ofNullable(rs.getString("profile")).map(Sha256::new),
                verdict,
                rs.getInt("attempts"),
                token,
                Deadline.in(Duration.ofMillis(Math.round(rs.getDouble("lease_remaining_seconds") * 1000))));
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    private record Candidate(RevisionRef ref, UUID artistId, ObjectKey key, Sha256 sha256, long sizeBytes) {}
}
