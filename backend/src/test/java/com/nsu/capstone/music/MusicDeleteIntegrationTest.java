package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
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

/** 곡 삭제 API(04 §1.3, ADR music_upload/09). PostgreSQL을 쓰고 저장소만 대역이다. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(properties = {"music.storage.enabled=true", "music.storage.bucket=nsu103-test"})
class MusicDeleteIntegrationTest extends EventIntegrationTestBase {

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
