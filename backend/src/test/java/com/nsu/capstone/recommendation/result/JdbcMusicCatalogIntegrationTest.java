package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import com.nsu.capstone.event.EventIntegrationTestBase;
import com.nsu.capstone.identity.domain.User;
import com.nsu.capstone.identity.domain.UserRole;
import com.nsu.capstone.music.domain.RightsBasis;
import java.time.Instant;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class JdbcMusicCatalogIntegrationTest extends EventIntegrationTestBase {

    @Autowired
    private MusicCatalog catalog;

    private SongRows songs;
    private User artist;

    @BeforeEach
    void prepareArtist() {
        songs = new SongRows(jdbcTemplate, uuidV7Generator);
        artist = newUser(UserRole.ARTIST, "artist@example.com");
        jdbcTemplate.update("UPDATE users SET created_at = '2026-09-01T00:00:00Z' WHERE id = ?", artist.getId());
    }

    @Test
    void readsTheActiveRevisionAndTheCurrentValuesOfASong() {
        UUID musicId = songs.song(artist.getId(), "첫 곡");
        songs.revision(musicId, 1, "FAILED");
        songs.revision(musicId, 2, "ACTIVE");

        assertThat(catalog.facts(List.of(musicId)))
                .containsExactly(entry(
                        musicId,
                        new MusicFacts(
                                musicId,
                                artist.getId(),
                                "첫 곡",
                                false,
                                OptionalLong.of(2),
                                RightsBasis.DECLARED,
                                false,
                                false,
                                Instant.parse("2026-09-01T00:00:00Z"))));
    }

    /** 교체한 새 음원이 처리 중이면 곡은 있고 지금 쓸 revision이 없다. */
    @Test
    void knowsASongThatHasNoActiveRevision() {
        UUID musicId = songs.song(artist.getId(), "첫 곡");
        songs.revision(musicId, 1, "FAILED");
        songs.revision(musicId, 2, "PROCESSING");

        assertThat(catalog.facts(List.of(musicId)))
                .hasEntrySatisfying(
                        musicId, facts -> assertThat(facts.activeRevision()).isEmpty());
    }
}
