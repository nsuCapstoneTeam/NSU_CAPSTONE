package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import javax.sql.DataSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;

/** AI 입력 거절 창구(ADR music_upload/05 §5·§6). PostgreSQL을 쓰고 저장소만 대역이다. */
@Import(AiInputRejectionsIntegrationTest.StoreDouble.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu205-test",
            "music.ai-rejection.delete-enabled=true"
        })
@ExtendWith(OutputCaptureExtension.class)
class AiInputRejectionsIntegrationTest extends EventIntegrationTestBase {

    @TestConfiguration(proxyBeanMethods = false)
    static class StoreDouble {
        @Bean
        @Primary
        RecordingObjectStore recordingObjectStore() {
            return new RecordingObjectStore();
        }
    }

    @Autowired
    private AiInputRejections rejections;

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private MusicTable table;

    @Autowired
    private RecordingObjectStore store;

    @Autowired
    private MusicRequestSlots slots;

    @Autowired
    private MusicProperties properties;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ArtistWriteAccess artistAccess;

    @Autowired
    private DataSource dataSource;

    private final SecureRandom random = new SecureRandom();

    private User artist;

    @BeforeEach
    void createArtist() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "ai-rejection-artist@example.com");
    }

    /** 곡 표가 users를 참조하므로 다른 테스트의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteMusicRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 처리_중인_revision을_거절하면_FAILED가_되고_곡이_삭제된다() {
        MusicTable.NewSong song = uploadedSong();

        AiInputRejections.Outcome outcome = rejections.reject(song.musicId(), 1);

        assertThat(outcome).isEqualTo(AiInputRejections.Outcome.DELETED);
        assertThat(revisionStatuses(song.musicId())).containsExactly("1:FAILED");
        Map<String, Object> row = songRow(song.musicId());
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(row.get("deleted_reason")).isEqualTo("AI_INPUT_REJECTED");
        assertThat(((Number) row.get("audio_revision")).longValue()).isEqualTo(2);
    }

    @Test
    void 삭제가_커밋되면_모든_원본과_이용허락서와_등록증을_지운다() {
        MusicTable.NewSong song = uploadedSong();
        ObjectKey replacement = addLatestRevision(song, 2);
        ObjectKey certificate = recordCertificate(song);

        rejections.reject(song.musicId(), 2);

        assertThat(store.deletes)
                .containsExactlyInAnyOrder(
                        song.audioKey().getValue(),
                        replacement.getValue(),
                        song.licenses().getFirst().key().getValue(),
                        certificate.getValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "ACTIVE"})
    void 처리_중이_아닌_revision을_거절하면_아무것도_바꾸지_않는다(String status) {
        MusicTable.NewSong song = uploadedSong();
        setRevisionStatus(song, 1, status);

        AiInputRejections.Outcome outcome = rejections.reject(song.musicId(), 1);

        assertThat(outcome).isEqualTo(AiInputRejections.Outcome.NOT_APPLICABLE);
        assertThat(revisionStatuses(song.musicId())).containsExactly("1:" + status);
        assertNotDeleted(song.musicId());
    }

    @Test
    void 없는_곡을_거절하면_NOT_APPLICABLE이다() {
        assertThat(rejections.reject(UUID.randomUUID(), 1)).isEqualTo(AiInputRejections.Outcome.NOT_APPLICABLE);
    }

    @Test
    void 이미_삭제한_곡은_revision만_FAILED가_되고_NOT_APPLICABLE이다() {
        MusicTable.NewSong song = uploadedSong();
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED' WHERE id = ?",
                song.musicId());

        AiInputRejections.Outcome outcome = rejections.reject(song.musicId(), 1);

        assertThat(outcome).isEqualTo(AiInputRejections.Outcome.NOT_APPLICABLE);
        assertThat(revisionStatuses(song.musicId())).containsExactly("1:FAILED");
        assertThat(songRow(song.musicId())).containsEntry("audio_revision", 1L);
        assertThat(store.deletes).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "WITHDRAWN"})
    void ACTIVE가_아닌_계정의_곡도_삭제한다(String accountStatus) {
        MusicTable.NewSong song = uploadedSong();
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", accountStatus, artist.getId());

        assertThat(rejections.reject(song.musicId(), 1)).isEqualTo(AiInputRejections.Outcome.DELETED);
    }

    @Test
    void 자동_삭제가_꺼져_있으면_revision만_FAILED가_되고_KEPT다() {
        MusicTable.NewSong song = uploadedSong();
        AiInputRejections.Outcome outcome = deletionDisabled().reject(song.musicId(), 1);

        assertKept(outcome, song);
    }

    @Test
    void 권리_중단된_곡은_지우지_않는다() {
        MusicTable.NewSong song = uploadedSong();
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", song.musicId());

        assertKept(rejections.reject(song.musicId(), 1), song);
    }

    @Test
    void 시연_시드_곡은_지우지_않는다() {
        MusicTable.NewSong song = uploadedSong();
        makeDemoSeed(song);

        assertKept(rejections.reject(song.musicId(), 1), song);
    }

    @Test
    void ACTIVE_revision이_있는_곡은_지우지_않는다() {
        MusicTable.NewSong song = uploadedSong();
        setRevisionStatus(song, 1, "ACTIVE");
        addLatestRevision(song, 2);

        AiInputRejections.Outcome outcome = rejections.reject(song.musicId(), 2);

        assertThat(outcome).isEqualTo(AiInputRejections.Outcome.KEPT);
        assertThat(revisionStatuses(song.musicId())).containsExactly("1:ACTIVE", "2:FAILED");
        assertThat(songRow(song.musicId())).containsEntry("deleted_at", null).containsEntry("audio_revision", 2L);
        assertThat(store.deletes).isEmpty();
    }

    @Test
    void 그_뒤에_새_원본이_올라온_revision을_거절하면_지우지_않는다() {
        MusicTable.NewSong song = uploadedSong();
        addLatestRevision(song, 2);

        AiInputRejections.Outcome outcome = rejections.reject(song.musicId(), 1);

        assertThat(outcome).isEqualTo(AiInputRejections.Outcome.KEPT);
        assertThat(revisionStatuses(song.musicId())).containsExactly("1:FAILED", "2:PROCESSING");
        assertThat(songRow(song.musicId())).containsEntry("deleted_at", null).containsEntry("audio_revision", 2L);
        assertThat(store.deletes).isEmpty();
    }

    /** 길이 설정을 넓혔던 때 받은 곡은 지금 설정이 좁아도 AI의 길이 거절로 지워진다(ADR music_upload/05 §5). */
    @ParameterizedTest
    @ValueSource(longs = {55_999_000L, 60_001_000L})
    void 거절한_revision의_길이가_AI_범위_밖이면_지우지_않고_이유를_OUT_OF_RANGE로_남긴다(long durationMicros, CapturedOutput output) {
        MusicTable.NewSong song = uploadedSong(durationMicros);

        AiInputRejections.Outcome outcome = rejections.reject(song.musicId(), 1);

        assertKept(outcome, song);
        assertResultLine(output, song.musicId(), "audioRevision=1, result=KEPT, reason=OUT_OF_RANGE\"");
    }

    @ParameterizedTest
    @ValueSource(longs = {56_000_000L, 60_000_000L})
    void 거절한_revision의_길이가_AI_범위의_경계면_삭제한다(long durationMicros) {
        MusicTable.NewSong song = uploadedSong(durationMicros);

        assertThat(rejections.reject(song.musicId(), 1)).isEqualTo(AiInputRejections.Outcome.DELETED);
    }

    @Test
    void 결과마다_로그_한_줄에_곡과_revision과_결과와_유지_이유를_남기고_제목은_남기지_않는다(CapturedOutput output) {
        MusicTable.NewSong deleted = uploadedSong();
        MusicTable.NewSong disabled = uploadedSong();
        MusicTable.NewSong suspended = uploadedSong();
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", suspended.musicId());
        MusicTable.NewSong seed = uploadedSong();
        makeDemoSeed(seed);
        MusicTable.NewSong active = uploadedSong();
        setRevisionStatus(active, 1, "ACTIVE");
        addLatestRevision(active, 2);
        MusicTable.NewSong replaced = uploadedSong();
        addLatestRevision(replaced, 2);

        rejections.reject(deleted.musicId(), 1);
        deletionDisabled().reject(disabled.musicId(), 1);
        rejections.reject(suspended.musicId(), 1);
        rejections.reject(seed.musicId(), 1);
        rejections.reject(active.musicId(), 2);
        rejections.reject(replaced.musicId(), 1);
        UUID missing = UUID.randomUUID();
        rejections.reject(missing, 7);

        assertResultLine(output, deleted.musicId(), "audioRevision=1, result=DELETED\"");
        assertResultLine(output, disabled.musicId(), "audioRevision=1, result=KEPT, reason=DISABLED\"");
        assertResultLine(output, suspended.musicId(), "audioRevision=1, result=KEPT, reason=SUSPENDED\"");
        assertResultLine(output, seed.musicId(), "audioRevision=1, result=KEPT, reason=DEMO_SEED\"");
        assertResultLine(output, active.musicId(), "audioRevision=2, result=KEPT, reason=HAS_ACTIVE\"");
        assertResultLine(output, replaced.musicId(), "audioRevision=1, result=KEPT, reason=NOT_LATEST\"");
        assertResultLine(output, missing, "audioRevision=7, result=NOT_APPLICABLE\"");
        assertThat(output.getAll()).doesNotContain("비밀 제목");
    }

    /** 로그는 한 줄이 JSON 하나다. 메시지가 그 값으로 끝나는지까지 본다. */
    private static void assertResultLine(CapturedOutput output, UUID musicId, String ending) {
        assertThat(output.getAll().lines().filter(line -> line.contains("musicId=" + musicId)))
                .singleElement()
                .asString()
                .contains("musicId=" + musicId + ", " + ending);
    }

    private void makeDemoSeed(MusicTable.NewSong song) {
        jdbcTemplate.update(
                "UPDATE music SET rights_basis = 'DEMO_SEED', is_cover = NULL, is_own_composition = NULL,"
                        + " has_third_party_rights = NULL, is_collectively_managed = NULL,"
                        + " rights_warranty_version = NULL, rights_warranted_at = NULL WHERE id = ?",
                song.musicId());
    }

    private void assertKept(AiInputRejections.Outcome outcome, MusicTable.NewSong song) {
        assertThat(outcome).isEqualTo(AiInputRejections.Outcome.KEPT);
        assertThat(revisionStatuses(song.musicId())).containsExactly("1:FAILED");
        assertNotDeleted(song.musicId());
    }

    @Test
    void 쓰기_허가를_모두_잡아_두면_상한_안에_예외로_끝나고_revision은_PROCESSING으로_남는다() {
        MusicTable.NewSong song = uploadedSong();
        List<MusicRequestSlots.Slot> held = takeAllWritePermits();
        try {
            assertUnavailableWithinLimit(() -> rejections.reject(song.musicId(), 1));
        } finally {
            held.forEach(MusicRequestSlots.Slot::close);
        }
        assertUntouched(song);
    }

    @Test
    void 아티스트_잠금을_상한_안에_못_잡으면_예외로_끝나고_허가를_돌려준다() throws SQLException {
        MusicTable.NewSong song = uploadedSong();

        try (Connection other = MusicFixtures.holdSongLock(dataSource, artist.getId())) {
            assertUnavailableWithinLimit(() -> rejections.reject(song.musicId(), 1));
            other.rollback();
        }

        assertUntouched(song);
        takeAllWritePermits().forEach(MusicRequestSlots.Slot::close);
    }

    @Test
    void 아티스트_잠금_뒤_revision_행이_오래_잠겨_있으면_문장_상한보다_먼저_503이고_허가를_돌려준다() throws SQLException {
        MusicTable.NewSong song = uploadedSong();

        try (Connection other = holdRevisionRow(song, "FOR UPDATE")) {
            assertUnavailableWithinLimit(() -> rejections.reject(song.musicId(), 1));
            other.rollback();
        }

        assertUntouched(song);
        takeAllWritePermits().forEach(MusicRequestSlots.Slot::close);
    }

    @Test
    void revision_행의_공유_잠금_보유자를_차례로_기다리다_문장_상한에_걸리면_원래_예외이고_허가를_돌려준다() throws Exception {
        MusicTable.NewSong song = uploadedSong();
        List<Connection> holders = new ArrayList<>();
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            // 보유자 하나를 기다리는 시간(1.5초)은 lock_timeout 안이고, 합(12초)은 statement_timeout 10초를 넘는다
            for (int number = 0; number < 8; number++) {
                holders.add(holdRevisionRow(song, "FOR SHARE"));
            }
            Future<AiInputRejections.Outcome> rejection = thread.submit(() -> rejections.reject(song.musicId(), 1));
            // 작업자가 늦게 시작하면 기다리는 보유자 수가 줄어 누적 대기가 상한에 못 미친다
            MusicFixtures.awaitLockWaiter(
                    jdbcTemplate, "UPDATE music_audio_revisions SET processing_status = 'FAILED'");
            for (Connection holder : holders) {
                if (rejection.isDone()) {
                    break;
                }
                Thread.sleep(1500);
                holder.rollback();
            }

            assertThatThrownBy(() -> rejection.get(10, TimeUnit.SECONDS))
                    .cause()
                    .isInstanceOf(QueryTimeoutException.class)
                    .hasStackTraceContaining("statement timeout");
        } finally {
            for (Connection holder : holders) {
                holder.close();
            }
            thread.shutdownNow();
        }

        assertUntouched(song);
        takeAllWritePermits().forEach(MusicRequestSlots.Slot::close);
    }

    @Test
    void 다른_트랜잭션_안에서_부르면_IllegalStateException이고_아무것도_바꾸지_않는다() {
        MusicTable.NewSong song = uploadedSong();
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> outer.execute(status -> rejections.reject(song.musicId(), 1)))
                .isInstanceOf(IllegalStateException.class);

        assertUntouched(song);
    }

    @Test
    void 쓰기_허가가_모두_잡혀_있어도_다른_트랜잭션_안에서_부르면_기다리지_않고_IllegalStateException이다() {
        MusicTable.NewSong song = uploadedSong();
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        List<MusicRequestSlots.Slot> held = takeAllWritePermits();
        try {
            assertThatThrownBy(() -> outer.execute(status -> rejections.reject(song.musicId(), 1)))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            held.forEach(MusicRequestSlots.Slot::close);
        }
        assertUntouched(song);
    }

    @Test
    void 같은_거절을_동시에_두_번_부르면_하나만_곡을_삭제한다() throws Exception {
        MusicTable.NewSong song = uploadedSong();
        ExecutorService threads = Executors.newFixedThreadPool(2);

        try (Connection other = MusicFixtures.holdSongLock(dataSource, artist.getId())) {
            Future<AiInputRejections.Outcome> first = threads.submit(() -> rejections.reject(song.musicId(), 1));
            Future<AiInputRejections.Outcome> second = threads.submit(() -> rejections.reject(song.musicId(), 1));
            // 둘 다 잠금에서 기다리게 한 뒤 함께 풀어, 실제로 겹치게 한다
            MusicFixtures.awaitSongLockWaiters(jdbcTemplate, 2);
            other.rollback();

            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(
                            AiInputRejections.Outcome.DELETED, AiInputRejections.Outcome.NOT_APPLICABLE);
        } finally {
            threads.shutdownNow();
        }
        assertThat(songRow(song.musicId())).containsEntry("audio_revision", 2L);
    }

    @Test
    void 커밋_뒤_객체를_지우지_못해도_DELETED이고_지우지_못한_키마다_WARN_한_줄을_남긴다(CapturedOutput output) {
        MusicTable.NewSong song = uploadedSong();
        store.deleteFailures.add(song.audioKey().getValue());

        AiInputRejections.Outcome outcome = rejections.reject(song.musicId(), 1);

        assertThat(outcome).isEqualTo(AiInputRejections.Outcome.DELETED);
        for (ObjectKey key : List.of(song.audioKey(), song.licenses().getFirst().key())) {
            assertThat(output.getAll()
                            .lines()
                            .filter(line -> line.contains("\"level\":\"WARN\"") && line.contains(key.getValue())))
                    .hasSize(1);
        }
    }

    @Test
    void 커밋하지_못하고_롤백하면_객체를_지우지_않는다() {
        MusicTable.NewSong song = uploadedSong();
        // 커밋할 때에야 실패하게 해, 삭제할 키를 이미 모은 뒤의 롤백을 만든다
        jdbcTemplate.execute("CREATE FUNCTION nsu205_reject_commit() RETURNS trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'rejected at commit' USING ERRCODE = '23514'; END $$");
        jdbcTemplate.execute("CREATE CONSTRAINT TRIGGER nsu205_reject_commit AFTER UPDATE OF deleted_at ON music"
                + " DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION nsu205_reject_commit()");
        try {
            assertThatThrownBy(() -> rejections.reject(song.musicId(), 1))
                    .hasStackTraceContaining("rejected at commit");
        } finally {
            jdbcTemplate.execute("DROP FUNCTION nsu205_reject_commit() CASCADE");
        }

        assertUntouched(song);
    }

    @Test
    void 커밋_결과를_모르면_객체를_남기고_어느_곡인지_WARN을_남기며_다시_부르면_NOT_APPLICABLE이다(CapturedOutput output) {
        MusicTable.NewSong song = uploadedSong();
        PlatformTransactionManager losingResponse =
                mock(PlatformTransactionManager.class, delegatesTo(transactionManager));
        doAnswer(commit -> {
                    transactionManager.commit(commit.getArgument(0));
                    throw new TransactionSystemException("커밋 응답을 잃었다");
                })
                .when(losingResponse)
                .commit(any());
        AiInputRejections unsure = new AiInputRejections(
                new MusicTransactions(slots, losingResponse, jdbc, artistAccess, store, Duration.ofMinutes(2)),
                table,
                Duration.ofSeconds(3),
                true);

        assertThatThrownBy(() -> unsure.reject(song.musicId(), 1))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_SERVER_ERROR));

        assertThat(store.deletes).isEmpty();
        // 결과 줄은 없고, 남은 객체를 찾을 수 있게 어느 곡인지만 남긴다
        assertThat(output.getAll().lines().filter(line -> line.contains("musicId=" + song.musicId())))
                .singleElement()
                .asString()
                .contains("\"level\":\"WARN\"", "musicId=" + song.musicId() + ", audioRevision=1")
                .doesNotContain("result=", "커밋 응답을 잃었다");
        takeAllWritePermits().forEach(MusicRequestSlots.Slot::close);
        assertThat(rejections.reject(song.musicId(), 1)).isEqualTo(AiInputRejections.Outcome.NOT_APPLICABLE);
    }

    private Connection holdRevisionRow(MusicTable.NewSong song, String lockMode) throws SQLException {
        Connection connection = dataSource.getConnection();
        try {
            connection.setAutoCommit(false);
            try (PreparedStatement lock = connection.prepareStatement(
                    "SELECT 1 FROM music_audio_revisions WHERE music_id = ? AND audio_revision = 1 " + lockMode)) {
                lock.setObject(1, song.musicId());
                lock.executeQuery().close();
            }
            return connection;
        } catch (SQLException | RuntimeException failure) {
            try {
                connection.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private void assertUntouched(MusicTable.NewSong song) {
        assertThat(revisionStatuses(song.musicId())).containsExactly("1:PROCESSING");
        assertNotDeleted(song.musicId());
    }

    private List<MusicRequestSlots.Slot> takeAllWritePermits() {
        return MusicFixtures.takeAllWritePermits(slots, properties.writePermits());
    }

    /** 기본 대기 상한은 3초다. */
    private static void assertUnavailableWithinLimit(ThrowingCallable call) {
        long started = System.nanoTime();

        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MUSIC_UPLOAD_UNAVAILABLE));

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(6));
    }

    private AiInputRejections deletionDisabled() {
        return new AiInputRejections(transactions, table, Duration.ofSeconds(3), false);
    }

    private void setRevisionStatus(MusicTable.NewSong song, long number, String status) {
        jdbcTemplate.update(
                "UPDATE music_audio_revisions SET processing_status = ? WHERE music_id = ? AND audio_revision = ?",
                status,
                song.musicId(),
                number);
    }

    private void assertNotDeleted(UUID musicId) {
        assertThat(songRow(musicId)).containsEntry("deleted_at", null).containsEntry("audio_revision", 1L);
        assertThat(store.deletes).isEmpty();
    }

    /** 원본 교체(NSU-103)로 올라온 새 revision. 아직 그 경로가 없어 행을 직접 넣는다. */
    private ObjectKey addLatestRevision(MusicTable.NewSong song, long number) {
        ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());
        jdbcTemplate.update(
                "INSERT INTO music_audio_revisions (music_id, artist_id, audio_revision, object_key, audio_format,"
                        + " size_bytes, sha256, duration_micros, processing_status, created_at)"
                        + " VALUES (?, ?, ?, ?, 'MP3', 1, decode(?, 'hex'), 58000000, 'PROCESSING', now())",
                song.musicId(),
                artist.getId(),
                number,
                key.getValue(),
                randomSha256().hex());
        jdbcTemplate.update("UPDATE music SET audio_revision = ? WHERE id = ?", number, song.musicId());
        return key;
    }

    private ObjectKey recordCertificate(MusicTable.NewSong song) {
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());
        UUID verificationId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity_verifications WHERE user_id = ?", UUID.class, artist.getId());
        ObjectKey certificate = ObjectKey.rightsEvidence(UUID.randomUUID());
        return write(scope -> {
            table.recordRegistration(
                    scope.lockArtist(artist.getId()),
                    new MusicTable.Registration(
                            song.musicId(),
                            new RegistrationNumber("DEMO-C-2026-000001"),
                            NOW,
                            verificationId,
                            certificate,
                            RegistrySource.DEMO));
            return certificate;
        });
    }

    private <T> T write(Function<MusicTransactions.Scope, T> body) {
        return transactions.write(Deadline.in(Duration.ofSeconds(3)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, body);
    }

    /** 업로드가 만드는 것과 같은 곡. 이용허락서 하나가 있고 revision 1은 처리 중이다. */
    private MusicTable.NewSong uploadedSong() {
        return uploadedSong(58_000_000L);
    }

    private MusicTable.NewSong uploadedSong(long durationMicros) {
        IncomingFile document = MusicFixtures.file(new byte[] {1});
        MusicTable.NewSong song = new MusicTable.NewSong(
                uuidV7Generator.generate(),
                new MusicTitle("비밀 제목 새벽의 노래"),
                new RightsDeclaration(false, true, true, false, "v1"),
                ObjectKey.aiSample(UUID.randomUUID()),
                new AudioFacts(AudioFormat.MP3, durationMicros),
                1,
                randomSha256(),
                NOW,
                List.of(new MusicTable.NewLicense(
                        uuidV7Generator.generate(),
                        ObjectKey.rightsEvidence(UUID.randomUUID()),
                        new ContentVerdict.License(document, randomSha256(), EvidenceFormat.PDF))));
        return write(scope -> {
            table.insertUpload(scope.lockArtist(artist.getId()), song);
            return song;
        });
    }

    private Sha256 randomSha256() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return new Sha256(HexFormat.of().formatHex(bytes));
    }

    private Map<String, Object> songRow(UUID musicId) {
        return jdbcTemplate.queryForMap("SELECT * FROM music WHERE id = ?", musicId);
    }

    private List<String> revisionStatuses(UUID musicId) {
        return jdbcTemplate.queryForList(
                "SELECT audio_revision || ':' || processing_status FROM music_audio_revisions"
                        + " WHERE music_id = ? ORDER BY audio_revision",
                String.class,
                musicId);
    }
}
