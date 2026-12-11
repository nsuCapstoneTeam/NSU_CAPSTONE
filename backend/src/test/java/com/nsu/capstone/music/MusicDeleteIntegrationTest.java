package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** 곡 삭제 API(04 §1.3, ADR music_upload/09). PostgreSQL을 쓰고 저장소만 대역이다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(properties = {"music.storage.enabled=true", "music.storage.bucket=nsu103-test"})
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

        for (UUID target : List.of(othersSong.musicId(), UUID.randomUUID(), rejected.musicId(), deletedTwice.musicId())) {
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
                .readTree(mockMvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsString())
                .path("paths")
                .path("/api/v1/me/music/{musicId}")
                .path("delete");

        assertThat(operation.path("responses").propertyNames())
                .containsExactlyInAnyOrder("204", "400", "401", "403", "404", "409", "429", "503");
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
        UUID ownerId = jdbcTemplate.queryForObject("SELECT artist_id FROM music WHERE id = ?", UUID.class, song.musicId());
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
                            new RegistrationNumber("DEMO-C-2026-" + song.musicId().toString().substring(0, 6)),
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
