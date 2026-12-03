package com.nsu.capstone.recommendation.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;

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

    @Test
    void tellsWhichSongsAreDeletedOrSuspended() {
        UUID deleted = activeSong("지운 곡");
        UUID suspended = activeSong("중단한 곡");
        jdbcTemplate.update("UPDATE music SET deleted_at = now() WHERE id = ?", deleted);
        jdbcTemplate.update("UPDATE music SET suspended_at = now() WHERE id = ?", suspended);

        assertThat(catalog.facts(List.of(deleted, suspended)).values())
                .extracting(MusicFacts::musicId, MusicFacts::deleted, MusicFacts::suspended)
                .containsExactlyInAnyOrder(tuple(deleted, true, false), tuple(suspended, false, true));
    }

    private UUID activeSong(String title) {
        UUID musicId = songs.song(artist.getId(), title);
        songs.revision(musicId, 1, "ACTIVE");
        return musicId;
    }
}
