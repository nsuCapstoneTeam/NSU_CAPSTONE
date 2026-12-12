package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.BusinessException;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.application.ArtistWriteAccess;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** 곡 삭제 API(04 §1.3, ADR music_upload/09). PostgreSQL을 쓰고 저장소만 대역이다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@ExtendWith(OutputCaptureExtension.class)
@TestPropertySource(
        properties = {
            "music.storage.enabled=true",
            "music.storage.bucket=nsu103-test",
            // 테스트가 정리 작업을 직접 부른다
            "music.deleted-file-sweep.interval=PT1H",
            "music.ai-rejection.delete-enabled=true"
        })
class MusicDeleteIntegrationTest extends EventIntegrationTestBase {

    /** 삭제가 바꾸는 칸. 바이트 배열 칸은 값으로 비교되지 않아 뺀다. */
    private static final String SONG_STATE =
            "SELECT id, deleted_at, deleted_reason, audio_revision, suspended_at FROM music ORDER BY id";

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private MusicTable table;

    @Autowired
    private RecordingObjectStore store;

    @Autowired
    private DeletedMusicFileSweeper sweeper;

    @Autowired
    private AiInputRejections rejections;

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

    @LocalServerPort
    private int port;

    private final SecureRandom random = new SecureRandom();

    private User artist;

    @BeforeEach
    void createArtist() {
        store.reset();
        artist = newUser(UserRole.ARTIST, "delete-artist@example.com");
    }

    /** 곡 표가 users를 참조하므로 다른 테스트의 사용자 정리가 막히지 않게 지운다. */
    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
        jdbcTemplate.update("DELETE FROM identity_verifications");
        jdbcTemplate.update("DELETE FROM identity_verification_attempts");
    }

    @Test
    void 자기_곡을_지우면_204이고_곡_행이_ARTIST_DELETED로_남으며_번호만_1_오른다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);

        deleteSong(artist, song.musicId().toString())
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        Map<String, Object> row = songRow(song.musicId());
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(row).containsEntry("deleted_reason", "ARTIST_DELETED").containsEntry("audio_revision", 2L);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM music_audio_revisions WHERE music_id = ?", Long.class, song.musicId()))
                .isEqualTo(1L);
    }

    @Test
    void 남의_곡_없는_곡_이미_지운_곡은_404_MUSIC_NOT_FOUND이고_어떤_행도_바뀌지_않는다() throws Exception {
        User other = newUser(UserRole.ARTIST, "delete-other@example.com");
        MusicTable.NewSong othersSong = insertSong(other);
        MusicTable.NewSong rejected = insertSong(artist);
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'AI_INPUT_REJECTED', audio_revision = 2"
                        + " WHERE id = ?",
                rejected.musicId());
        MusicTable.NewSong deletedTwice = insertSong(artist);
        deleteSong(artist, deletedTwice.musicId().toString()).andExpect(status().isNoContent());
        List<Map<String, Object>> before = jdbcTemplate.queryForList(SONG_STATE);

        for (UUID target :
                List.of(othersSong.musicId(), UUID.randomUUID(), rejected.musicId(), deletedTwice.musicId())) {
            deleteSong(artist, target.toString())
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("MUSIC_NOT_FOUND"));
        }

        assertThat(jdbcTemplate.queryForList(SONG_STATE)).isEqualTo(before);
    }

    @Test
    void 권리_중단된_곡은_409_MUSIC_RIGHTS_SUSPENDED이고_행과_파일이_그대로다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", song.musicId());
        List<Map<String, Object>> before = jdbcTemplate.queryForList(SONG_STATE);

        deleteSong(artist, song.musicId().toString())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MUSIC_RIGHTS_SUSPENDED"));

        assertThat(jdbcTemplate.queryForList(SONG_STATE)).isEqualTo(before);
        assertThat(store.deletes).isEmpty();
    }

    @Test
    void 재개_트랜잭션이_곡_행을_먼저_잠그고_커밋하면_기다렸던_삭제는_204이고_곡이_지워진다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", song.musicId());
        int status;
        try (Connection resume = dataSource.getConnection();
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            resume.setAutoCommit(false);
            try (PreparedStatement clear =
                    resume.prepareStatement("UPDATE music SET suspended_at = NULL WHERE id = ?")) {
                clear.setObject(1, song.musicId());
                clear.executeUpdate();
            }
            Future<Integer> deletion = executor.submit(() -> deleteStatus(song));
            awaitDoneOrLockWaiter(deletion, "suspended_at IS NOT NULL FROM music");
            resume.commit();
            status = deletion.get(10, TimeUnit.SECONDS);
        }

        assertThat(status).isEqualTo(204);
        assertThat(songRow(song.musicId()))
                .containsEntry("deleted_reason", "ARTIST_DELETED")
                .containsEntry("suspended_at", null);
    }

    @Test
    void 삭제가_먼저_곡_행을_잠가_중단을_확인하면_재개는_삭제_트랜잭션이_끝난_뒤_적용된다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", song.musicId());
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> resumed =
                    transactions.write(Deadline.in(Duration.ofSeconds(10)), ErrorCode.MUSIC_DELETE_BUSY, scope -> {
                        assertThat(table.lockLiveSongSuspension(
                                        scope.lockArtistOfAnyStatus(artist.getId()), song.musicId()))
                                .contains(true);
                        Future<Integer> resume = executor.submit(() -> jdbcTemplate.update(
                                "UPDATE music SET suspended_at = NULL WHERE id = ?", song.musicId()));
                        // 이 트랜잭션 안에서는 pg_stat_activity가 첫 조회의 모습으로 고정되므로 다른 연결에서 기다린다
                        awaitOutside(executor.submit(() -> {
                            MusicFixtures.awaitLockWaiter(jdbcTemplate, "SET suspended_at = NULL");
                            return null;
                        }));
                        assertThat(resume.isDone()).isFalse();
                        return resume;
                    });

            assertThat(resumed.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(songRow(song.musicId())).containsEntry("deleted_at", null).containsEntry("suspended_at", null);
    }

    private static void awaitOutside(Future<?> waiting) {
        try {
            waiting.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException | TimeoutException e) {
            throw new AssertionError(e.getCause() == null ? e : e.getCause());
        }
    }

    /** 삭제가 끝나거나 곡 행 잠금을 기다릴 때까지 5초 안에서 기다린다. 잠금 없이 먼저 끝난 삭제는 그 응답으로 단정한다. */
    private void awaitDoneOrLockWaiter(Future<?> pending, String queryPart) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!pending.isDone()) {
            Integer waiting = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' AND query LIKE ?",
                    Integer.class,
                    "%" + queryPart + "%");
            if (waiting != null && waiting > 0) {
                return;
            }
            assertThat(System.nanoTime()).as("삭제가 끝나지도 잠금을 기다리지도 않는다").isLessThan(deadline);
            Thread.sleep(20);
        }
    }

    @Test
    void 커밋하면_그_곡의_모든_revision_원본과_이용허락서와_등록증을_지운다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        ObjectKey replacement = addLatestRevision(song, 2);
        ObjectKey certificate = recordCertificate(song);
        store.reset();

        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());

        assertThat(store.deletes)
                .containsExactlyInAnyOrder(
                        song.audioKey().getValue(),
                        replacement.getValue(),
                        song.licenses().getFirst().key().getValue(),
                        certificate.getValue());
    }

    @Test
    void 커밋_뒤_파일_삭제가_실패해도_204이고_곡은_지워져_있다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        store.deleteFailures.add(song.audioKey().getValue());

        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());

        assertThat(songRow(song.musicId())).containsEntry("deleted_reason", "ARTIST_DELETED");
    }

    @Test
    void API_문서에_곡_삭제와_응답_코드가_있다() throws Exception {
        JsonNode operation = objectMapper
                .readTree(mockMvc.perform(get("/v3/api-docs"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("paths")
                .path("/api/v1/me/music/{musicId}")
                .path("delete");

        assertThat(operation.path("responses").propertyNames())
                .containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "429", "503");
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "1-1-1-1-1"})
    void 정규형_UUID가_아닌_곡_식별자는_400_INVALID_MUSIC_ID다(String raw) throws Exception {
        deleteSong(artist, raw)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_MUSIC_ID"));
    }

    @ParameterizedTest
    @CsvSource({"SUSPENDED, 204", "WITHDRAWN, 401"})
    void 정지한_아티스트는_본인확인_없이_자기_곡을_지우고_탈퇴한_계정의_토큰은_401이다(String accountStatus, int expected) throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        jdbcTemplate.update("UPDATE users SET status = ? WHERE id = ?", accountStatus, artist.getId());

        deleteSong(artist, song.musicId().toString()).andExpect(status().is(expected));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PROCESSING", "ACTIVE", "FAILED", "DEMO_SEED"})
    void 처리_상태와_권리_근거와_상관없이_지운다(String state) throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        if (state.equals("DEMO_SEED")) {
            jdbcTemplate.update(
                    "UPDATE music SET rights_basis = 'DEMO_SEED', is_cover = NULL, is_own_composition = NULL,"
                            + " has_third_party_rights = NULL, is_collectively_managed = NULL,"
                            + " rights_warranty_version = NULL, rights_warranted_at = NULL WHERE id = ?",
                    song.musicId());
        } else {
            jdbcTemplate.update(
                    "UPDATE music_audio_revisions SET processing_status = ? WHERE music_id = ?", state, song.musicId());
        }

        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());

        assertThat(songRow(song.musicId())).containsEntry("deleted_reason", "ARTIST_DELETED");
    }

    @Test
    void 같은_아티스트의_곡_쓰기가_잠금을_오래_쥐면_상한_안에_503_MUSIC_DELETE_BUSY이고_곡이_그대로다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        try (Connection holder = MusicFixtures.holdSongLock(dataSource, artist.getId())) {
            long started = System.nanoTime();

            deleteSong(artist, song.musicId().toString())
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("MUSIC_DELETE_BUSY"))
                    .andExpect(header().doesNotExist("Retry-After"));

            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
            holder.rollback();
        }
        assertThat(songRow(song.musicId())).containsEntry("deleted_at", null);
    }

    @Test
    void 아티스트_잠금을_오래_기다린_뒤_곡_행이_잠겨_있어도_두_대기를_합쳐_상한_안에_503_MUSIC_DELETE_BUSY다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        Duration artistLockWait = properties.writeWait().minusSeconds(1);
        MvcResult result;
        Duration elapsed;
        try (Connection rowHolder = dataSource.getConnection();
                Connection artistHolder = MusicFixtures.holdSongLock(dataSource, artist.getId());
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            rowHolder.setAutoCommit(false);
            try (PreparedStatement lockRow =
                    rowHolder.prepareStatement("SELECT 1 FROM music WHERE id = ? FOR UPDATE")) {
                lockRow.setObject(1, song.musicId());
                lockRow.executeQuery();
            }
            long started = System.nanoTime();
            Future<MvcResult> deletion = executor.submit(
                    () -> deleteSong(artist, song.musicId().toString()).andReturn());
            MusicFixtures.awaitSongLockWaiters(jdbcTemplate, 1);
            // 아티스트 잠금 대기가 상한의 대부분을 쓴 뒤에 풀어야 곡 행 대기가 남은 시간만 쓰는지 드러난다
            Thread.sleep(Math.max(
                    0,
                    artistLockWait.toMillis()
                            - Duration.ofNanos(System.nanoTime() - started).toMillis()));
            artistHolder.rollback();
            result = deletion.get(10, TimeUnit.SECONDS);
            elapsed = Duration.ofNanos(System.nanoTime() - started);
            rowHolder.rollback();
        }

        assertThat(result.getResponse().getStatus()).isEqualTo(503);
        assertThat(result.getResponse().getContentAsString()).contains("MUSIC_DELETE_BUSY");
        assertThat(elapsed).isLessThan(properties.writeWait().plusSeconds(1));
        assertThat(songRow(song.musicId())).containsEntry("deleted_at", null);
    }

    @Test
    void 커밋_결과를_모르면_500이고_빠른_삭제를_하지_않는다() {
        MusicTable.NewSong song = insertSong(artist);
        store.reset();
        MusicDeletions unsure = new MusicDeletions(
                new MusicTransactions(
                        slots, commitThenFail(), jdbc, artistAccess, store, properties.transactionTimeout()),
                table,
                properties.writeWait(),
                true);

        assertThatThrownBy(() -> unsure.delete(artist.getId(), song.musicId().toString()))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_SERVER_ERROR));

        assertThat(songRow(song.musicId())).containsEntry("deleted_reason", "ARTIST_DELETED");
        assertThat(store.deletes).isEmpty();
    }

    @Test
    void multipart_본문의_곡_삭제는_인증보다_먼저_415다() throws Exception {
        mockMvc.perform(delete("/api/v1/me/music/" + UUID.randomUUID()).contentType(MediaType.MULTIPART_FORM_DATA))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void 지운_곡은_목록과_곡_수에서_바로_빠지고_같은_파일로_새_곡을_올릴_수_있다() throws Exception {
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, artist.getId());
        byte[] audio = MusicFixtures.lameMp3("mpeg1-stereo-60s");
        String first = uploadedMusicId(audio);
        insertSong(artist);
        insertSong(artist);

        deleteSong(artist, first).andExpect(status().isNoContent());

        String body = mockMvc.perform(get("/api/v1/me/music").header("Authorization", bearer(artist)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(objectMapper.readTree(body).path("items").size()).isEqualTo(2);
        assertThat(body).doesNotContain(first);
        assertThat(uploadedMusicId(audio)).isNotEqualTo(first);
    }

    private String uploadedMusicId(byte[] audio) throws Exception {
        HttpResponse<String> response = MusicRequests.upload(port, bearer(artist), MusicRequests.validUpload(audio));
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return objectMapper.readTree(response.body()).path("musicId").asString();
    }

    private PlatformTransactionManager commitThenFail() {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return transactionManager.getTransaction(definition);
            }

            @Override
            public void commit(TransactionStatus status) {
                transactionManager.commit(status);
                throw new TransactionSystemException("connection lost");
            }

            @Override
            public void rollback(TransactionStatus status) {
                transactionManager.rollback(status);
            }
        };
    }

    @Test
    void 정리_작업은_지운_곡의_모든_파일을_다시_지우고_정리를_표시한다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        ObjectKey replacement = addLatestRevision(song, 2);
        ObjectKey certificate = recordCertificate(song);
        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());
        store.reset();

        sweeper.sweep();

        assertThat(store.deletes)
                .containsExactlyInAnyOrder(
                        song.audioKey().getValue(),
                        replacement.getValue(),
                        song.licenses().getFirst().key().getValue(),
                        certificate.getValue());
        assertThat(songRow(song.musicId()).get("objects_purged_at")).isNotNull();
    }

    @Test
    void 키를_하나라도_지우지_못한_곡은_표시하지_않고_1분_뒤로_미루며_다른_곡은_표시한다() throws Exception {
        MusicTable.NewSong refused = insertSong(artist);
        MusicTable.NewSong purged = insertSong(artist);
        deleteSong(artist, refused.musicId().toString()).andExpect(status().isNoContent());
        deleteSong(artist, purged.musicId().toString()).andExpect(status().isNoContent());
        store.reset();
        store.deleteRefusals.add(refused.audioKey().getValue());

        sweeper.sweep();

        Map<String, Object> left = jdbcTemplate.queryForMap(
                "SELECT objects_purged_at, objects_purge_attempts,"
                        + " objects_purge_due_at BETWEEN now() + interval '50 seconds' AND now() + interval '70 seconds'"
                        + " AS is_due_in_a_minute FROM music WHERE id = ?",
                refused.musicId());
        assertThat(left)
                .containsEntry("objects_purged_at", null)
                .containsEntry("objects_purge_attempts", 1)
                .containsEntry("is_due_in_a_minute", true);
        assertThat(songRow(purged.musicId()).get("objects_purged_at")).isNotNull();
    }

    @Test
    void 권리_중단된_채_지운_곡은_원본만_지우고_이용허락서와_등록증을_남긴_뒤_표시한다() {
        MusicTable.NewSong song = insertSong(artist);
        ObjectKey replacement = addLatestRevision(song, 2);
        recordCertificate(song);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", song.musicId());
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'ARTIST_DELETED' WHERE id = ?", song.musicId());
        store.reset();

        sweeper.sweep();

        assertThat(store.deletes).containsExactlyInAnyOrder(song.audioKey().getValue(), replacement.getValue());
        assertThat(songRow(song.musicId()).get("objects_purged_at")).isNotNull();
    }

    @Test
    void 커밋_직후_삭제와_정리_작업은_같은_키를_고른다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        addLatestRevision(song, 2);
        recordCertificate(song);
        store.reset();
        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());
        List<String> fastPath = List.copyOf(store.deletes);
        store.reset();

        sweeper.sweep();

        assertThat(store.deletes).hasSize(4).containsExactlyInAnyOrderElementsOf(fastPath);
    }

    @Test
    void 저장소_삭제가_예상하지_못한_예외로_끝나면_던지지_않고_어떤_곡도_표시하지_않는다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());
        store.reset();
        store.deleteFailures.add(song.audioKey().getValue());

        assertThatCode(sweeper::sweep).doesNotThrowAnyException();

        assertThat(songRow(song.musicId()))
                .containsEntry("objects_purged_at", null)
                .containsEntry("objects_purge_attempts", 1);
    }

    @Test
    void 다섯_번을_넘게_맡고도_정리하지_못한_곡마다_WARN_한_줄을_남긴다(CapturedOutput output) throws Exception {
        MusicTable.NewSong fifth = insertSong(artist);
        MusicTable.NewSong sixth = insertSong(artist);
        deleteSong(artist, fifth.musicId().toString()).andExpect(status().isNoContent());
        deleteSong(artist, sixth.musicId().toString()).andExpect(status().isNoContent());
        jdbcTemplate.update("UPDATE music SET objects_purge_attempts = 4 WHERE id = ?", fifth.musicId());
        jdbcTemplate.update("UPDATE music SET objects_purge_attempts = 5 WHERE id = ?", sixth.musicId());
        store.reset();
        store.deleteRefusals.add(fifth.audioKey().getValue());
        store.deleteRefusals.add(sixth.audioKey().getValue());

        sweeper.sweep();

        List<String> warnings = output.getAll()
                .lines()
                .filter(line -> line.contains("삭제한 곡의 파일을 여러 번 지우지 못했다"))
                .toList();
        assertThat(warnings).hasSize(1);
        assertThat(warnings.getFirst()).contains("WARN", sixth.musicId().toString(), "attempts=6");
    }

    @Test
    void 같은_곡을_동시에_두_번_지우면_하나는_204_하나는_404이고_번호는_한_번만_오른다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        List<Integer> statuses;
        try (Connection holder = MusicFixtures.holdSongLock(dataSource, artist.getId());
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> one = executor.submit(() -> deleteStatus(song));
            Future<Integer> other = executor.submit(() -> deleteStatus(song));
            MusicFixtures.awaitSongLockWaiters(jdbcTemplate, 2);
            holder.rollback();
            statuses = List.of(one.get(10, TimeUnit.SECONDS), other.get(10, TimeUnit.SECONDS));
        }

        assertThat(statuses).containsExactlyInAnyOrder(204, 404);
        assertThat(((Number) songRow(song.musicId()).get("audio_revision")).longValue())
                .isEqualTo(2);
    }

    @Test
    void 사용자_삭제와_AI_거절이_겹치면_하나만_곡을_지운다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        int status;
        AiInputRejections.Outcome outcome;
        try (Connection holder = MusicFixtures.holdSongLock(dataSource, artist.getId());
                ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<Integer> byArtist = executor.submit(() -> deleteStatus(song));
            Future<AiInputRejections.Outcome> byAi = executor.submit(() -> rejections.reject(song.musicId(), 1));
            MusicFixtures.awaitSongLockWaiters(jdbcTemplate, 2);
            holder.rollback();
            status = byArtist.get(10, TimeUnit.SECONDS);
            outcome = byAi.get(10, TimeUnit.SECONDS);
        }

        Map<String, Object> row = songRow(song.musicId());
        if (status == 204) {
            assertThat(outcome).isEqualTo(AiInputRejections.Outcome.NOT_APPLICABLE);
            assertThat(row).containsEntry("deleted_reason", "ARTIST_DELETED");
        } else {
            assertThat(status).isEqualTo(404);
            assertThat(outcome).isEqualTo(AiInputRejections.Outcome.DELETED);
            assertThat(row).containsEntry("deleted_reason", "AI_INPUT_REJECTED");
        }
        assertThat(((Number) row.get("audio_revision")).longValue()).isEqualTo(2);
    }

    @Test
    void 정리_작업은_기한이_지난_곡을_오래된_순으로_한_번에_정한_수만큼만_맡는다() throws Exception {
        MusicTable.NewSong oldest = insertSong(artist);
        MusicTable.NewSong older = insertSong(artist);
        MusicTable.NewSong newest = insertSong(artist);
        MusicTable.NewSong notYetDue = insertSong(artist);
        MusicTable.NewSong alreadyPurged = insertSong(artist);
        MusicTable.NewSong live = insertSong(artist);
        for (MusicTable.NewSong song : List.of(oldest, older, newest, notYetDue, alreadyPurged)) {
            deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());
        }
        setDeletedAt(oldest, "now() - interval '3 hours'");
        setDeletedAt(older, "now() - interval '2 hours'");
        setDeletedAt(newest, "now() - interval '1 hour'");
        jdbcTemplate.update(
                "UPDATE music SET objects_purge_due_at = now() + interval '1 hour' WHERE id = ?", notYetDue.musicId());
        jdbcTemplate.update("UPDATE music SET objects_purged_at = now() WHERE id = ?", alreadyPurged.musicId());

        List<DeletedMusicFiles.ClaimedSong> first = new DeletedMusicFiles(jdbc, Duration.ofSeconds(45)).claim(2);
        List<DeletedMusicFiles.ClaimedSong> rest = new DeletedMusicFiles(jdbc, Duration.ofSeconds(45)).claim(100);

        assertThat(first)
                .extracting(DeletedMusicFiles.ClaimedSong::musicId)
                .containsExactly(oldest.musicId(), older.musicId());
        assertThat(rest).extracting(DeletedMusicFiles.ClaimedSong::musicId).containsExactly(newest.musicId());
        assertThat(songRow(live.musicId())).containsEntry("objects_purge_attempts", 0);
        assertThat(songRow(notYetDue.musicId())).containsEntry("objects_purge_attempts", 0);
        assertThat(songRow(alreadyPurged.musicId())).containsEntry("objects_purge_attempts", 0);
    }

    private void setDeletedAt(MusicTable.NewSong song, String when) {
        jdbcTemplate.update("UPDATE music SET deleted_at = " + when + " WHERE id = ?", song.musicId());
    }

    @ParameterizedTest
    @CsvSource({"PT2M15S, 130, 140", "PT45S, 55, 65"})
    void 빌린_곡의_다음_시각은_재시도_간격과_인수_시간_가운데_긴_쪽만큼_미뤄진다(String lease, int fromSeconds, int toSeconds) throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());

        assertThat(new DeletedMusicFiles(jdbc, Duration.parse(lease)).claim(1)).hasSize(1);

        assertThat(jdbcTemplate.queryForObject(
                        "SELECT objects_purge_due_at BETWEEN now() + make_interval(secs => ?)"
                                + " AND now() + make_interval(secs => ?) FROM music WHERE id = ?",
                        Boolean.class,
                        fromSeconds,
                        toSeconds,
                        song.musicId()))
                .isTrue();
    }

    @Test
    void 정리_작업_두_개가_함께_돌면_서로_다른_곡을_맡는다() throws Exception {
        MusicTable.NewSong first = insertSong(artist);
        MusicTable.NewSong second = insertSong(artist);
        deleteSong(artist, first.musicId().toString()).andExpect(status().isNoContent());
        deleteSong(artist, second.musicId().toString()).andExpect(status().isNoContent());
        store.reset();
        DeletedMusicFiles otherServer = new DeletedMusicFiles(jdbc, Duration.ofSeconds(45));
        TransactionTemplate claimOpen = new TransactionTemplate(transactionManager);
        CountDownLatch claimed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        List<DeletedMusicFiles.ClaimedSong> held;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<List<DeletedMusicFiles.ClaimedSong>> holding = executor.submit(() -> claimOpen.execute(tx -> {
                List<DeletedMusicFiles.ClaimedSong> songs = otherServer.claim(1);
                claimed.countDown();
                awaitRelease(release);
                return songs;
            }));
            assertThat(claimed.await(10, TimeUnit.SECONDS)).isTrue();
            try {
                sweeper.sweep();
            } finally {
                release.countDown();
            }
            held = holding.get(10, TimeUnit.SECONDS);
        }

        assertThat(held).hasSize(1);
        UUID heldId = held.getFirst().musicId();
        MusicTable.NewSong swept = heldId.equals(first.musicId()) ? second : first;
        assertThat(store.deletes)
                .containsExactlyInAnyOrder(
                        swept.audioKey().getValue(),
                        swept.licenses().getFirst().key().getValue());
        assertThat(songRow(swept.musicId()).get("objects_purged_at")).isNotNull();
        assertThat(songRow(heldId)).containsEntry("objects_purged_at", null).containsEntry("objects_purge_attempts", 1);
    }

    @Test
    void 느린_저장소에서_묶음을_처리하는_동안_재시도_간격이_지나도_다른_정리_작업은_그_곡을_맡지_않는다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());
        store.reset();
        Duration lease =
                new DeletedMusicFileSweepProperties(Duration.ofHours(1), 1000).claimLease(Duration.ofSeconds(15));
        DeletedMusicFileSweeper slowServer =
                new DeletedMusicFileSweeper(new DeletedMusicFiles(jdbc, lease), table, store, 1000, true);
        CountDownLatch deleting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        store.beforeDelete = () -> {
            deleting.countDown();
            awaitRelease(release);
        };
        List<DeletedMusicFiles.ClaimedSong> retaken;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> slow = executor.submit(slowServer::sweep);
            assertThat(deleting.await(10, TimeUnit.SECONDS)).isTrue();
            try {
                // 첫 재시도 간격(1분)이 지난 것으로 다음 시각을 당긴다
                jdbcTemplate.update(
                        "UPDATE music SET objects_purge_due_at = objects_purge_due_at - interval '61 seconds'"
                                + " WHERE id = ?",
                        song.musicId());
                retaken = new DeletedMusicFiles(jdbc, lease).claim(1000);
            } finally {
                release.countDown();
            }
            slow.get(10, TimeUnit.SECONDS);
        }

        assertThat(retaken).isEmpty();
        assertThat(songRow(song.musicId()).get("objects_purged_at")).isNotNull();
        assertThat(songRow(song.musicId())).containsEntry("objects_purge_attempts", 1);
    }

    @Test
    void 먼저_시작한_권리_중단이_삭제_커밋_뒤에_적용되면_서류를_남기지_않는다() throws Exception {
        MusicTable.NewSong song = insertSong(artist);
        try (Connection suspension = dataSource.getConnection()) {
            suspension.setAutoCommit(false);
            try (Statement begin = suspension.createStatement()) {
                begin.execute("SELECT 1");
            }

            deleteSong(artist, song.musicId().toString()).andExpect(status().isNoContent());

            try (PreparedStatement suspend =
                    suspension.prepareStatement("UPDATE music SET suspended_at = now() WHERE id = ?")) {
                suspend.setObject(1, song.musicId());
                suspend.executeUpdate();
            }
            suspension.commit();
        }

        assertThat(songRow(song.musicId())).containsEntry("objects_retain_documents", false);
    }

    private static void awaitRelease(CountDownLatch release) {
        try {
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private int deleteStatus(MusicTable.NewSong song) throws Exception {
        return deleteSong(artist, song.musicId().toString())
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private ObjectKey addLatestRevision(MusicTable.NewSong song, long number) {
        ObjectKey key = ObjectKey.aiSample(UUID.randomUUID());
        jdbcTemplate.update(
                "INSERT INTO music_audio_revisions (music_id, artist_id, audio_revision, object_key, audio_format,"
                        + " size_bytes, sha256, duration_micros, processing_status, created_at)"
                        + " SELECT id, artist_id, ?, ?, 'MP3', 1, decode(?, 'hex'), 58000000, 'PROCESSING', now()"
                        + " FROM music WHERE id = ?",
                number,
                key.getValue(),
                randomSha256().hex(),
                song.musicId());
        jdbcTemplate.update("UPDATE music SET audio_revision = ? WHERE id = ?", number, song.musicId());
        return key;
    }

    private ObjectKey recordCertificate(MusicTable.NewSong song) {
        UUID ownerId =
                jdbcTemplate.queryForObject("SELECT artist_id FROM music WHERE id = ?", UUID.class, song.musicId());
        MusicFixtures.recordSandboxVerification(jdbcTemplate, uuidV7Generator, ownerId);
        UUID verificationId = jdbcTemplate.queryForObject(
                "SELECT id FROM identity_verifications WHERE user_id = ? ORDER BY verified_at DESC LIMIT 1",
                UUID.class,
                ownerId);
        ObjectKey certificate = ObjectKey.rightsEvidence(UUID.randomUUID());
        return transactions.write(Deadline.in(Duration.ofSeconds(3)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            table.recordRegistration(
                    scope.lockArtist(ownerId),
                    new MusicTable.Registration(
                            song.musicId(),
                            new RegistrationNumber(
                                    "DEMO-C-2026-" + song.musicId().toString().substring(0, 6)),
                            NOW,
                            verificationId,
                            certificate,
                            RegistrySource.DEMO));
            return certificate;
        });
    }

    private ResultActions deleteSong(User caller, String musicId) throws Exception {
        return mockMvc.perform(delete("/api/v1/me/music/" + musicId).header("Authorization", bearer(caller)));
    }

    private MusicTable.NewSong insertSong(User owner) {
        MusicTable.NewSong song = new MusicTable.NewSong(
                uuidV7Generator.generate(),
                new MusicTitle("새벽의 노래"),
                new RightsDeclaration(false, true, true, false, "v1"),
                ObjectKey.aiSample(UUID.randomUUID()),
                new AudioFacts(AudioFormat.MP3, 58_000_000L),
                1,
                randomSha256(),
                NOW,
                List.of(new MusicTable.NewLicense(
                        uuidV7Generator.generate(),
                        ObjectKey.rightsEvidence(UUID.randomUUID()),
                        new ContentVerdict.License(
                                MusicFixtures.file(new byte[] {1}), randomSha256(), EvidenceFormat.PDF))));
        return transactions.write(Deadline.in(Duration.ofSeconds(3)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            table.insertUpload(scope.lockArtist(owner.getId()), song);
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
}
