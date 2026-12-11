package com.nsu.capstone.music;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.global.exception.ErrorCode;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** 저장소를 끈 서버의 곡 삭제(04 §1.3, ADR music_upload/09 §5). */
@Import(MusicUploadIntegrationTest.StoreDouble.class)
@TestPropertySource(properties = {"music.storage.enabled=false", "music.deleted-file-sweep.interval=PT1H"})
class MusicDeleteStorageDisabledIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    private MusicTransactions transactions;

    @Autowired
    private MusicTable table;

    @Autowired
    private RecordingObjectStore store;

    @Autowired
    private DeletedMusicFileSweeper sweeper;

    @AfterEach
    void deleteRows() {
        jdbcTemplate.update("DELETE FROM music_rights_licenses");
        jdbcTemplate.update("DELETE FROM music_audio_revisions");
        jdbcTemplate.update("DELETE FROM music");
    }

    @Test
    void 저장소를_끈_서버에서도_204이고_저장소에_삭제를_보내지_않는다() throws Exception {
        User artist = newUser(UserRole.ARTIST, "delete-disabled@example.com");
        UUID musicId = insertSong(artist);
        store.reset();

        mockMvc.perform(delete("/api/v1/me/music/" + musicId).header("Authorization", bearer(artist)))
                .andExpect(status().isNoContent());

        assertThat(jdbcTemplate.queryForObject("SELECT deleted_reason FROM music WHERE id = ?", String.class, musicId))
                .isEqualTo("ARTIST_DELETED");
        assertThat(store.deletes).isEmpty();
    }

    @Test
    void 저장소를_끈_서버의_정리_작업은_곡을_맡지_않고_아무것도_지우지_않는다() {
        User artist = newUser(UserRole.ARTIST, "sweep-disabled@example.com");
        UUID musicId = insertSong(artist);
        jdbcTemplate.update(
                "UPDATE music SET deleted_at = now(), deleted_reason = 'ARTIST_DELETED' WHERE id = ?", musicId);
        store.reset();

        sweeper.sweep();

        assertThat(store.deletes).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT objects_purge_attempts FROM music WHERE id = ?", Integer.class, musicId))
                .isZero();
    }

    private UUID insertSong(User owner) {
        MusicTable.NewSong song = new MusicTable.NewSong(
                uuidV7Generator.generate(),
                new MusicTitle("새벽의 노래"),
                new RightsDeclaration(false, true, false, false, "v1"),
                ObjectKey.aiSample(UUID.randomUUID()),
                new AudioFacts(AudioFormat.MP3, 58_000_000L),
                1,
                new Sha256("%064d".formatted(1)),
                NOW,
                List.of());
        return transactions.write(Deadline.in(Duration.ofSeconds(3)), ErrorCode.MUSIC_UPLOAD_UNAVAILABLE, scope -> {
            table.insertUpload(scope.lockArtist(owner.getId()), song);
            return song.musicId();
        });
    }
}
